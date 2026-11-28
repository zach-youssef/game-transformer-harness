//! TFRecord files: a sequence of records, each a little-endian `u64` length, the masked
//! CRC-32C of those 8 bytes, the data, and the masked CRC-32C of the data. A file may be
//! gzip-compressed as a whole (TensorFlow's `GZIP` option, which RL Unplugged uses); the
//! reader detects it by the gzip magic.

use std::fs::File;
use std::io::{BufRead, BufReader, ErrorKind, Read};
use std::path::{Path, PathBuf};

use flate2::bufread::MultiGzDecoder;

use crate::{Error, Result, format_error};

const GZIP_MAGIC: [u8; 2] = [0x1f, 0x8b];
const MASK_DELTA: u32 = 0xa282_ead8;
/// The largest record read: a guard against a corrupt length allocating without bound.
pub const MAX_RECORD_BYTES: u64 = 1 << 31;

/// Reads a TFRecord file's records in order, checking both CRCs of each.
pub struct Records {
    path: PathBuf,
    reader: Box<dyn Read + Send>,
    gzipped: bool,
    index: u64,
}

impl Records {
    /// Opens `path`, gzipped or not.
    pub fn open(path: &Path) -> Result<Self> {
        let io = |source| Error::Io {
            path: path.to_owned(),
            source,
        };
        let mut file = BufReader::with_capacity(1 << 20, File::open(path).map_err(io)?);
        let gzipped = file.fill_buf().map_err(io)?.starts_with(&GZIP_MAGIC);
        let reader: Box<dyn Read + Send> = if gzipped {
            Box::new(MultiGzDecoder::new(file))
        } else {
            Box::new(file)
        };
        Ok(Self {
            path: path.to_owned(),
            reader,
            gzipped,
            index: 0,
        })
    }

    /// The number of records read so far.
    pub fn index(&self) -> u64 {
        self.index
    }

    /// Reads the next record's data into `data` (replacing its contents); false at the end
    /// of the file.
    ///
    /// # Errors
    /// [`Error::Format`] if the file ends inside a record, a CRC doesn't match or a length
    /// is over [`MAX_RECORD_BYTES`] or the gzip stream is truncated or corrupt;
    /// [`Error::Io`] if reading the file fails.
    pub fn next_into(&mut self, data: &mut Vec<u8>) -> Result<bool> {
        let mut header = [0u8; 12];
        if !self.read_or_eof(&mut header)? {
            return Ok(false);
        }
        let length_bytes: [u8; 8] = header[..8].try_into().expect("8 bytes");
        let length = u64::from_le_bytes(length_bytes);
        if masked_crc32c(&length_bytes) != u32::from_le_bytes(header[8..].try_into().expect("4")) {
            return Err(self.error("its length's CRC doesn't match"));
        }
        if length > MAX_RECORD_BYTES {
            return Err(self.error(format!("its length {length} is over {MAX_RECORD_BYTES}")));
        }
        data.clear();
        data.resize(usize::try_from(length).expect("under MAX_RECORD_BYTES"), 0);
        let mut crc = [0u8; 4];
        if !self.read_or_eof(data)? || !self.read_or_eof(&mut crc)? {
            return Err(self.error("the file ends inside it"));
        }
        if masked_crc32c(data) != u32::from_le_bytes(crc) {
            return Err(self.error("its data's CRC doesn't match"));
        }
        self.index += 1;
        Ok(true)
    }

    /// Fills `buf`; false if the file ends before its first byte (an empty `buf` is true).
    fn read_or_eof(&mut self, buf: &mut [u8]) -> Result<bool> {
        let mut filled = 0;
        while filled < buf.len() {
            match self.reader.read(&mut buf[filled..]) {
                Ok(0) if filled == 0 => return Ok(false),
                Ok(0) => return Err(self.error("the file ends inside it")),
                Ok(n) => filled += n,
                Err(error) if error.kind() == ErrorKind::Interrupted => {}
                // flate2's errors for a stream that is cut short or doesn't inflate.
                Err(error)
                    if self.gzipped
                        && matches!(
                            error.kind(),
                            ErrorKind::InvalidInput
                                | ErrorKind::InvalidData
                                | ErrorKind::UnexpectedEof
                        ) =>
                {
                    return Err(
                        self.error(format!("the gzip stream is truncated or corrupt ({error})"))
                    );
                }
                Err(source) => {
                    return Err(Error::Io {
                        path: self.path.clone(),
                        source,
                    });
                }
            }
        }
        Ok(true)
    }

    fn error(&self, reason: impl std::fmt::Display) -> Error {
        format_error(&self.path, format!("record {}: {reason}", self.index))
    }
}

/// TFRecord's masked CRC-32C (Castagnoli) of `data`.
pub fn masked_crc32c(data: &[u8]) -> u32 {
    let crc = crc32c(data);
    crc.rotate_right(15).wrapping_add(MASK_DELTA)
}

/// The CRC-32C (Castagnoli, reflected polynomial `0x82f63b78`) of `data`.
pub fn crc32c(data: &[u8]) -> u32 {
    let mut crc = !0u32;
    for &byte in data {
        crc = TABLE[((crc ^ u32::from(byte)) & 0xff) as usize] ^ (crc >> 8);
    }
    !crc
}

const TABLE: [u32; 256] = {
    let mut table = [0u32; 256];
    let mut i = 0;
    while i < 256 {
        let mut crc = i as u32;
        let mut bit = 0;
        while bit < 8 {
            crc = if crc & 1 == 1 {
                (crc >> 1) ^ 0x82f6_3b78
            } else {
                crc >> 1
            };
            bit += 1;
        }
        table[i] = crc;
        i += 1;
    }
    table
};

/// Frames `data` as one TFRecord record: for tests and test files.
pub fn encode_record(data: &[u8]) -> Vec<u8> {
    let length = (data.len() as u64).to_le_bytes();
    let mut out = Vec::with_capacity(data.len() + 16);
    out.extend_from_slice(&length);
    out.extend_from_slice(&masked_crc32c(&length).to_le_bytes());
    out.extend_from_slice(data);
    out.extend_from_slice(&masked_crc32c(data).to_le_bytes());
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn crc32c_matches_the_standard_check_value() {
        // RFC 3720, B.4, and every CRC-32C implementation's check value.
        assert_eq!(crc32c(b"123456789"), 0xe306_9283);
        assert_eq!(crc32c(&[0u8; 32]), 0x8a91_36aa);
        assert_eq!(crc32c(b""), 0);
    }
}

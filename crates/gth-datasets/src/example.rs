//! `tf.train.Example` records, parsed without protobuf code generation: an `Example` is a
//! `Features` message (field 1) whose field 1 is a map from a feature's name to its
//! `Feature`, one of a `BytesList` (field 1), `FloatList` (2) or `Int64List` (3), each holding
//! its values in field 1 (packed or not). Bytes values borrow the record.

use std::collections::BTreeMap;

/// One feature's values.
#[derive(Debug, Clone, PartialEq)]
pub enum Feature<'a> {
    Bytes(Vec<&'a [u8]>),
    Float(Vec<f32>),
    Int64(Vec<i64>),
}

impl Feature<'_> {
    /// The kind's name, for messages.
    pub fn kind(&self) -> &'static str {
        match self {
            Self::Bytes(_) => "bytes",
            Self::Float(_) => "float",
            Self::Int64(_) => "int64",
        }
    }
}

/// An `Example`'s features by name.
pub type Features<'a> = BTreeMap<&'a str, Feature<'a>>;

/// Parses a serialized `tf.train.Example`. A feature named twice keeps the last, as protobuf
/// map parsing does; fields these messages don't define are skipped.
///
/// # Errors
/// The reason, if `data` isn't a well-formed `Example`.
pub fn parse_example(data: &[u8]) -> Result<Features<'_>, String> {
    let mut features = Features::new();
    for field in Fields(data) {
        let (number, value) = field?;
        if number == 1 {
            for entry in Fields(value.bytes()?) {
                let (number, entry) = entry?;
                if number == 1 {
                    let (name, feature) = parse_entry(entry.bytes()?)?;
                    features.insert(name, feature);
                }
            }
        }
    }
    Ok(features)
}

fn parse_entry(data: &[u8]) -> Result<(&str, Feature<'_>), String> {
    let mut name = "";
    let mut feature = None;
    for field in Fields(data) {
        match field? {
            (1, value) => {
                name = std::str::from_utf8(value.bytes()?)
                    .map_err(|_| "a feature name isn't UTF-8".to_owned())?;
            }
            (2, value) => feature = parse_feature(value.bytes()?)?,
            _ => {}
        }
    }
    let feature = feature.ok_or_else(|| format!("feature {name:?} has no value list"))?;
    Ok((name, feature))
}

fn parse_feature(data: &[u8]) -> Result<Option<Feature<'_>>, String> {
    let mut feature = None;
    for field in Fields(data) {
        let (number, list) = field?;
        let list = list.bytes()?;
        feature = match number {
            1 => {
                let mut values = Vec::new();
                for value in Fields(list) {
                    if let (1, value) = value? {
                        values.push(value.bytes()?);
                    }
                }
                Some(Feature::Bytes(values))
            }
            2 => {
                let mut values = Vec::new();
                for value in Fields(list) {
                    match value? {
                        (1, Value::Fixed32(bits)) => values.push(f32::from_bits(bits)),
                        (1, Value::Bytes(packed)) => {
                            let (words, rest) = packed.as_chunks::<4>();
                            if !rest.is_empty() {
                                return Err("a packed float list isn't whole floats".to_owned());
                            }
                            values.extend(words.iter().map(|w| f32::from_le_bytes(*w)));
                        }
                        (1, _) => return Err("a float list holds a non-float".to_owned()),
                        _ => {}
                    }
                }
                Some(Feature::Float(values))
            }
            3 => {
                let mut values = Vec::new();
                for value in Fields(list) {
                    match value? {
                        // int64 is two's complement in a varint.
                        (1, Value::Varint(v)) => values.push(v as i64),
                        (1, Value::Bytes(mut packed)) => {
                            while !packed.is_empty() {
                                values.push(varint(&mut packed)? as i64);
                            }
                        }
                        (1, _) => return Err("an int64 list holds a non-varint".to_owned()),
                        _ => {}
                    }
                }
                Some(Feature::Int64(values))
            }
            _ => feature,
        };
    }
    Ok(feature)
}

/// A field's value, by wire type.
enum Value<'a> {
    Varint(u64),
    Fixed64,
    Bytes(&'a [u8]),
    Fixed32(u32),
}

impl<'a> Value<'a> {
    fn bytes(self) -> Result<&'a [u8], String> {
        match self {
            Self::Bytes(bytes) => Ok(bytes),
            _ => Err("a message field isn't length-delimited".to_owned()),
        }
    }
}

/// The fields of a message, in order, as `(field number, value)`.
struct Fields<'a>(&'a [u8]);

impl<'a> Iterator for Fields<'a> {
    type Item = Result<(u64, Value<'a>), String>;

    fn next(&mut self) -> Option<Self::Item> {
        if self.0.is_empty() {
            return None;
        }
        let field = next_field(&mut self.0);
        if field.is_err() {
            self.0 = &[];
        }
        Some(field)
    }
}

fn next_field<'a>(data: &mut &'a [u8]) -> Result<(u64, Value<'a>), String> {
    let key = varint(data)?;
    let value = match key & 7 {
        0 => Value::Varint(varint(data)?),
        1 => {
            take(data, 8)?;
            Value::Fixed64
        }
        2 => {
            let length = usize::try_from(varint(data)?).map_err(|_| "a length overflows")?;
            Value::Bytes(take(data, length)?)
        }
        5 => Value::Fixed32(u32::from_le_bytes(
            take(data, 4)?.try_into().expect("4 bytes"),
        )),
        wire => return Err(format!("unsupported protobuf wire type {wire}")),
    };
    Ok((key >> 3, value))
}

fn take<'a>(data: &mut &'a [u8], n: usize) -> Result<&'a [u8], String> {
    if data.len() < n {
        return Err("a protobuf field runs past the record's end".to_owned());
    }
    let (head, rest) = data.split_at(n);
    *data = rest;
    Ok(head)
}

fn varint(data: &mut &[u8]) -> Result<u64, String> {
    let mut value = 0u64;
    for shift in (0..64).step_by(7) {
        let (&byte, rest) = data
            .split_first()
            .ok_or("a protobuf varint runs past the record's end")?;
        *data = rest;
        value |= u64::from(byte & 0x7f) << shift;
        if byte < 0x80 {
            return Ok(value);
        }
    }
    Err("a protobuf varint is longer than 10 bytes".to_owned())
}

/// Serializes features as a `tf.train.Example` (floats and int64s packed, as TensorFlow
/// writes them): for tests and test files.
pub fn encode_example(features: &[(&str, Feature<'_>)]) -> Vec<u8> {
    let mut map = Vec::new();
    for (name, feature) in features {
        let mut list = Vec::new();
        let number = match feature {
            Feature::Bytes(values) => {
                for value in values {
                    put_bytes(&mut list, 1, value);
                }
                1
            }
            Feature::Float(values) => {
                let packed: Vec<u8> = values.iter().flat_map(|v| v.to_le_bytes()).collect();
                put_bytes(&mut list, 1, &packed);
                2
            }
            Feature::Int64(values) => {
                let mut packed = Vec::new();
                for &v in values {
                    put_varint(&mut packed, v as u64);
                }
                put_bytes(&mut list, 1, &packed);
                3
            }
        };
        let mut value = Vec::new();
        put_bytes(&mut value, number, &list);
        let mut entry = Vec::new();
        put_bytes(&mut entry, 1, name.as_bytes());
        put_bytes(&mut entry, 2, &value);
        put_bytes(&mut map, 1, &entry);
    }
    let mut example = Vec::new();
    put_bytes(&mut example, 1, &map);
    example
}

fn put_bytes(out: &mut Vec<u8>, number: u64, bytes: &[u8]) {
    put_varint(out, (number << 3) | 2);
    put_varint(out, bytes.len() as u64);
    out.extend_from_slice(bytes);
}

fn put_varint(out: &mut Vec<u8>, mut value: u64) {
    while value >= 0x80 {
        out.push((value as u8) | 0x80);
        value >>= 7;
    }
    out.push(value as u8);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trips_every_kind() {
        let features = [
            (
                "frames",
                Feature::Bytes(vec![b"ab".as_slice(), b"".as_slice()]),
            ),
            ("rewards", Feature::Float(vec![0.0, -1.0, 2.5])),
            (
                "actions",
                Feature::Int64(vec![0, 5, -3, i64::MAX, i64::MIN]),
            ),
            ("empty", Feature::Int64(vec![])),
        ];
        let data = encode_example(&features);
        let parsed = parse_example(&data).unwrap();
        assert_eq!(parsed.len(), 4);
        for (name, feature) in &features {
            assert_eq!(&parsed[name], feature, "{name}");
        }
    }

    #[test]
    fn reads_unpacked_values() {
        // FloatList and Int64List with one value per field, which TensorFlow also accepts.
        let mut floats = Vec::new();
        for v in [1.5f32, -2.0] {
            put_varint(&mut floats, (1 << 3) | 5);
            floats.extend_from_slice(&v.to_le_bytes());
        }
        let mut ints = Vec::new();
        for v in [7u64, (-1i64) as u64] {
            put_varint(&mut ints, 1 << 3);
            put_varint(&mut ints, v);
        }
        let mut map = Vec::new();
        for (name, number, list) in [("f", 2, floats), ("i", 3, ints)] {
            let mut value = Vec::new();
            put_bytes(&mut value, number, &list);
            let mut entry = Vec::new();
            put_bytes(&mut entry, 1, name.as_bytes());
            put_bytes(&mut entry, 2, &value);
            put_bytes(&mut map, 1, &entry);
        }
        let mut data = Vec::new();
        put_bytes(&mut data, 1, &map);
        let parsed = parse_example(&data).unwrap();
        assert_eq!(parsed["f"], Feature::Float(vec![1.5, -2.0]));
        assert_eq!(parsed["i"], Feature::Int64(vec![7, -1]));
    }

    #[test]
    fn refuses_truncated_and_malformed_records() {
        let data = encode_example(&[("a", Feature::Int64(vec![1, 2, 3]))]);
        for end in 1..data.len() {
            assert!(parse_example(&data[..end]).is_err(), "cut at {end}");
        }
        assert!(parse_example(&[0x0b]).unwrap_err().contains("wire type 3"));
        assert!(parse_example(&[0x08; 11]).is_err());
    }
}

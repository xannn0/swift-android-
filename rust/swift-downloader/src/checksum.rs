use sha1::Sha1;
use sha2::{Digest, Sha256, Sha512};

/// Expected digest of a download. Hex strings are compared case-insensitively.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Checksum { Sha1(String), Sha256(String), Sha512(String), None }

pub(crate) enum Hasher { Sha1(Sha1), Sha256(Sha256), Sha512(Sha512), None }

impl Checksum {
    pub(crate) fn hasher(&self) -> Hasher {
        match self {
            Checksum::Sha1(_) => Hasher::Sha1(Sha1::new()),
            Checksum::Sha256(_) => Hasher::Sha256(Sha256::new()),
            Checksum::Sha512(_) => Hasher::Sha512(Sha512::new()),
            Checksum::None => Hasher::None,
        }
    }
    pub(crate) fn expected(&self) -> Option<&str> {
        match self { Checksum::Sha1(s) | Checksum::Sha256(s) | Checksum::Sha512(s) => Some(s), Checksum::None => None }
    }
}

impl Hasher {
    pub(crate) fn update(&mut self, data: &[u8]) {
        match self { Hasher::Sha1(h) => h.update(data), Hasher::Sha256(h) => h.update(data), Hasher::Sha512(h) => h.update(data), Hasher::None => {} }
    }
    pub(crate) fn finish(self) -> String {
        match self {
            Hasher::Sha1(h) => hex::encode(h.finalize()),
            Hasher::Sha256(h) => hex::encode(h.finalize()),
            Hasher::Sha512(h) => hex::encode(h.finalize()),
            Hasher::None => String::new(),
        }
    }
}

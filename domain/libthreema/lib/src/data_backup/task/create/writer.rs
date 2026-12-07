use libthreema_macros::Name;

use crate::{
    common::keys::DataBackupPageKey,
    data_backup::{
        DataBackupCreateInternalErrorCause, DataBackupEncodeErrorSource,
        cipher::{PageEncryptor, PageNumber},
        common::{Category, Offset, Page, PageLength},
    },
    utils::{
        bytes::{ByteWriter as _, ByteWriterError, OwnedVecByteWriter},
        debug::Name as _,
    },
};

/// Checkpoint to construct a new/subsequent [`PageWriter`] from.
pub(super) struct PageWriterCheckpoint {
    pub(super) key: DataBackupPageKey,
    pub(super) offset: Offset,
}

/// Buffers incoming page data to create encrypted pages from it.
#[derive(Name)]
pub(super) struct PageWriter {
    length: PageLength,
    encryptor: PageEncryptor,
    number: PageNumber,
    offset: Offset,
    data: Vec<u8>,
}
impl PageWriter {
    pub(super) fn new(checkpoint: PageWriterCheckpoint, category: Category) -> Self {
        let length = category.page_length();
        Self {
            length,
            encryptor: PageEncryptor::new(checkpoint.key, category),
            number: PageNumber::new(),
            offset: checkpoint.offset,
            data: Vec::with_capacity(length.length as usize),
        }
    }

    /// Return the buffered amount of bytes contained in the writer.
    ///
    /// Note: This is the raw amount of page data, ignoring any overhead from encoding and encrypting pages.
    #[cfg(test)]
    #[inline]
    pub(super) fn buffered_length(&self) -> usize {
        self.data.len()
    }

    /// Add page data to the writer's buffer.
    #[inline]
    pub(super) fn add_data(&mut self, data: &[u8]) {
        self.data.extend_from_slice(data);
    }

    #[inline]
    fn encode_and_encrypt_page(
        length: PageLength,
        encryptor: &PageEncryptor,
        number: &mut PageNumber,
        offset: &mut Offset,
        data: &[u8],
    ) -> Result<Vec<u8>, DataBackupCreateInternalErrorCause> {
        // Encode the page.
        let encoded_page = Page::encode(length, data)?;

        // Encrypt the page.
        //
        // Note: If the encryption fails, we already have increased the internal page number. But the caller
        // is not expected to continue using the writer in case of errors anyways.
        let encrypted_page = encryptor.encrypt(number, encoded_page)?;

        // Update the offset.
        offset
            .add(encrypted_page.len())
            .ok_or_else(|| DataBackupCreateInternalErrorCause::from("Resulting page offset exceeds u64"))?;

        Ok(encrypted_page)
    }

    fn next_complete(&mut self) -> Result<Option<Vec<u8>>, DataBackupCreateInternalErrorCause> {
        // Get the next correctly sized page, if sufficient bytes are available.
        let length = self.length.length as usize;
        if self.data.len() < length {
            return Ok(None);
        }
        let content = self.data.drain(..length);

        // Encode and encrypt the page.
        Ok(Some(Self::encode_and_encrypt_page(
            self.length,
            &self.encryptor,
            &mut self.number,
            &mut self.offset,
            content.as_slice(),
        )?))
    }

    /// Encode and encrypt all available complete pages.
    pub(super) fn drain_complete(&mut self) -> Result<Vec<u8>, DataBackupCreateInternalErrorCause> {
        // Write all complete pages.
        let mut writer = OwnedVecByteWriter::new_empty();
        while let Some(page) = self.next_complete()? {
            writer
                .write(&page)
                .map_err(|error| DataBackupCreateInternalErrorCause::EncodingFailed {
                    name: Self::NAME,
                    source: DataBackupEncodeErrorSource::from(error),
                })?;
        }
        Ok(writer.into_inner())
    }

    /// Dissolve, encoding and encrypting all remaining pages, padding any excess bytes.
    pub(super) fn drain_all(
        mut self,
    ) -> Result<(Vec<u8>, PageWriterCheckpoint), DataBackupCreateInternalErrorCause> {
        let mut writer = OwnedVecByteWriter::new_empty();
        let encoding_failed = |error: ByteWriterError| DataBackupCreateInternalErrorCause::EncodingFailed {
            name: Self::NAME,
            source: DataBackupEncodeErrorSource::from(error),
        };

        // Write all complete pages.
        while let Some(page) = self.next_complete()? {
            writer.write(&page).map_err(encoding_failed)?;
        }

        // Write the last (incomplete) page, if any bytes are available.
        if !self.data.is_empty() {
            let page = Self::encode_and_encrypt_page(
                self.length,
                &self.encryptor,
                &mut self.number,
                &mut self.offset,
                &self.data,
            )?;
            writer.write(&page).map_err(encoding_failed)?;
        }

        Ok((
            writer.into_inner(),
            PageWriterCheckpoint {
                key: self.encryptor.dissolve(),
                offset: self.offset,
            },
        ))
    }

    #[cfg(test)]
    pub(super) fn offset(&self) -> u64 {
        self.offset.0
    }
}

#[cfg(test)]
mod tests {
    use assert_matches::assert_matches;
    use libthreema_dependencies::crypto::{chacha20, cipher::KeyInit as _};
    use rstest::rstest;

    use crate::{
        common::keys::DataBackupPageKey,
        data_backup::{
            DataBackupCreateInternalErrorCause,
            cipher::{PageEncryptor, PageNumber},
            common::{Category, Offset, PageLength},
            task::create::PageWriter,
        },
    };

    fn key() -> DataBackupPageKey {
        DataBackupPageKey(chacha20::ChaCha20Poly1305::new(&[1_u8; 32].into()))
    }

    const fn category() -> Category {
        Category::UserData
    }

    const fn page_length() -> PageLength {
        category().page_length()
    }

    fn page_writer() -> PageWriter {
        let length = page_length();
        PageWriter {
            length,
            encryptor: PageEncryptor::new(key(), category()),
            number: PageNumber::new(),
            offset: Offset(0),
            data: Vec::with_capacity(length.length as usize),
        }
    }

    #[test]
    fn buffered_length() {
        let mut writer = page_writer();
        writer.add_data(&[1_u8; 5]);
        assert_eq!(writer.buffered_length(), 5);
    }

    #[test]
    fn encode_and_encrypt() -> anyhow::Result<()> {
        let mut number = PageNumber::new();
        let initial_number = PageNumber::new();
        let mut offset = Offset(0);

        let encrypted_page = PageWriter::encode_and_encrypt_page(
            page_length(),
            &PageEncryptor::new(key(), category()),
            &mut number,
            &mut offset,
            b"Hallo ich bin bruno de kamerama",
        )?;
        assert_eq!(encrypted_page.len(), page_length().length_with_overhead as usize,);
        assert_eq!(offset.0, encrypted_page.len() as u64);
        // Check that the number changed.
        assert_ne!(initial_number, number);

        Ok(())
    }

    #[test]
    fn encode_and_encrypt_exceed_page_size() {
        let result = PageWriter::encode_and_encrypt_page(
            page_length(),
            &PageEncryptor::new(key(), category()),
            &mut PageNumber::new(),
            &mut Offset(0),
            &[1_u8; page_length().length.checked_add(1000).unwrap() as usize],
        );
        assert_matches!(result, Err(DataBackupCreateInternalErrorCause::Other(_)));
    }

    #[test]
    fn next_complete() -> anyhow::Result<()> {
        let mut writer = page_writer();
        let data = &[1_u8; 3_000_000];
        writer.add_data(data);

        let encrypted_page = writer.next_complete()?.unwrap();
        assert_eq!(encrypted_page.len(), writer.length.length_with_overhead as usize);
        assert_eq!(
            writer.buffered_length(),
            data.len().checked_sub(writer.length.length as usize).unwrap()
        );

        Ok(())
    }

    #[rstest]
    #[case(&[])]
    #[case(&[1_u8; (page_length().length-1) as usize])]
    fn next_complete_small(#[case] data: &[u8]) -> anyhow::Result<()> {
        let mut writer = page_writer();
        writer.add_data(data);

        let result = writer.next_complete()?;
        assert_eq!(result, None);
        assert_eq!(writer.buffered_length(), data.len());

        Ok(())
    }

    #[test]
    fn drain_complete_no_complete_page() -> anyhow::Result<()> {
        let mut writer = page_writer();
        let data = &[2_u8; (page_length().length - 1) as usize];
        writer.add_data(data);

        let result = writer.drain_complete()?;
        assert_eq!(result.len(), 0);
        assert_eq!(writer.buffered_length(), data.len());

        Ok(())
    }

    #[rstest]
    #[case::one_page(&[1_u8; page_length().length as usize])]
    #[case::multiple_pages(&[2_u8; (page_length().length + 5) as usize])]
    fn drain_complete(#[case] data: &[u8]) -> anyhow::Result<()> {
        let mut writer = page_writer();
        let offset = writer.offset();
        writer.add_data(data);
        let num_pages = data.len().checked_div(page_length().length as usize).unwrap();

        let result = writer.drain_complete()?;
        // Check that the number of handed out bytes is correct.
        assert_eq!(
            result.len(),
            num_pages
                .checked_mul(page_length().length_with_overhead as usize)
                .unwrap()
        );
        // Check that the remaining bytes are correct.
        assert_eq!(
            writer.buffered_length(),
            data.len()
                .checked_sub(
                    page_length()
                        .length
                        .checked_mul(num_pages.try_into().unwrap())
                        .unwrap() as usize
                )
                .unwrap()
        );
        // Check that the offset was correctly moved.
        assert_eq!(writer.offset(), offset.checked_add(result.len() as u64).unwrap());

        Ok(())
    }

    #[rstest]
    #[case::empty(&[])]
    #[case::smaller_than_page(b"Ein guter Gaul springt nur so hoch wie er muss")]
    #[case::one_page(&[1_u8; page_length().length as usize])]
    #[case::larger_than_page(&[1_u8; (page_length().length + 5) as usize])]
    fn drain_all(#[case] data: &[u8]) -> anyhow::Result<()> {
        let mut writer = page_writer();
        let length_with_overhead = writer.length.length_with_overhead as usize;
        writer.add_data(data);
        let pages = {
            if data.len().rem_euclid(writer.length.length as usize) == 0 {
                data.len().checked_div(writer.length.length as usize).unwrap()
            } else {
                data.len()
                    .checked_div(writer.length.length as usize)
                    .unwrap()
                    .checked_add(1)
                    .unwrap()
            }
        };

        let (data, entry) = writer.drain_all()?;
        assert_eq!(entry.offset.0, data.len() as u64);
        assert_eq!(data.len(), pages.checked_mul(length_with_overhead).unwrap());

        Ok(())
    }

    #[test]
    fn drain_all_excess_offset() {
        let length = page_length();
        let mut writer = PageWriter {
            length,
            encryptor: PageEncryptor::new(key(), category()),
            number: PageNumber::new(),
            offset: Offset(u64::MAX),
            data: Vec::with_capacity(length.length as usize),
        };
        writer.add_data(b"Heisser Sommer");

        let result = writer.drain_all();
        assert!(result.is_err_and(|error| matches!(error, DataBackupCreateInternalErrorCause::Other(_))));
    }
}

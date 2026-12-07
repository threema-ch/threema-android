use crate::{
    common::keys::DataBackupPageKey,
    data_backup::{
        DataBackupRestoreContractViolationCause, DataBackupRestoreError, DataBackupRestoreInternalErrorCause,
        TARGET_INSTRUCTION_BUFFER_LENGTH,
        cipher::{PageDecryptor, PageNumber},
        common::{Category, CategorySpan, Offset, Page},
    },
    utils::frame::{FixedLengthFrameDecoder, FrameDelimiter, VariableLengthFrameDecoder},
};

/// Buffers a stream of data from decrypted and decoded pages for subsequent processing.
pub(super) trait PageDataBuffer {
    /// Add page data to the buffer.
    fn add_data(&mut self, data: &[u8]);
}
impl<const LENGTH: usize> PageDataBuffer for FixedLengthFrameDecoder<LENGTH> {
    fn add_data(&mut self, data: &[u8]) {
        let _ = self.add_chunks(&[data]);
    }
}
impl<const DELIMITER_LENGTH: usize, TDelimiter: FrameDelimiter<DELIMITER_LENGTH>> PageDataBuffer
    for VariableLengthFrameDecoder<DELIMITER_LENGTH, TDelimiter>
{
    fn add_data(&mut self, data: &[u8]) {
        let _ = self.add_chunks(&[data]);
    }
}

/// Checkpoint to construct a new/subsequent [`PageReader`] from.
pub(super) struct PageReaderCheckpoint {
    pub(super) key: DataBackupPageKey,
}

/// A batch span of encrypted pages to feed into the reader.
///
/// Note: The contained length must be `N * length-with-overhead` with `N >= 1`.
#[derive(Debug)]
#[cfg_attr(test, derive(PartialEq))]
pub(super) struct PageBatch {
    pub(super) offset: Offset,
    pub(super) length: u32,
}

/// Buffers incoming encrypted pages to decrypt page data from it.
pub(super) struct PageReader<TBuffer: PageDataBuffer> {
    decryptor: PageDecryptor,
    number: PageNumber,
    span: CategorySpan,
    buffer: TBuffer,
    max_batch_length: u32,
}
impl<TBuffer: PageDataBuffer> PageReader<TBuffer> {
    pub(super) fn new(
        checkpoint: PageReaderCheckpoint,
        category: Category,
        span: CategorySpan,
        buffer: TBuffer,
    ) -> Result<Self, DataBackupRestoreInternalErrorCause> {
        // Compute the largest multiple of page length (with overhead) that fits into the target instruction
        // buffer length, but never less than a single page, so a batch is never zero.
        let max_batch_length = {
            let length_with_overhead = span.page_length.length_with_overhead;
            TARGET_INSTRUCTION_BUFFER_LENGTH
                .checked_rem(length_with_overhead)
                .and_then(|remainder| TARGET_INSTRUCTION_BUFFER_LENGTH.checked_sub(remainder))
                .ok_or_else(|| {
                    DataBackupRestoreInternalErrorCause::Other("Computed batch length overflowed".to_owned())
                })?
                .max(length_with_overhead)
        };
        Ok(Self {
            decryptor: PageDecryptor::new(checkpoint.key, category),
            number: PageNumber::new(),
            span,
            buffer,
            max_batch_length,
        })
    }

    /// Hand out the underlying buffer implementation for draining / post-processing of the page data buffer.
    #[inline]
    pub(super) fn buffer(&mut self) -> &mut TBuffer {
        &mut self.buffer
    }

    /// Request the next batch of pages, or [`None`] if the page category has been read into the buffer
    /// completely.
    #[inline]
    pub(super) fn next_batch(&self) -> Result<Option<PageBatch>, DataBackupRestoreError> {
        let remaining_length = self.span.length().ok_or_else(|| {
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::Other(format!(
                "Invalid category span {:?}",
                self.span
            )))
        })?;
        if remaining_length == 0 {
            return Ok(None);
        }
        Ok(Some(PageBatch {
            offset: self.span.start,
            length: remaining_length.min(self.max_batch_length),
        }))
    }

    /// Add an encrypted page by decrypting and decoding it into the reader's buffer.
    pub(super) fn add_pages(
        &mut self,
        offset: Offset,
        encrypted_pages: &[u8],
    ) -> Result<(), DataBackupRestoreError> {
        // Validate offset.
        if offset != self.span.start {
            return Err(DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::UnexpectedPageOffset {
                    expected_offset: self.span.start.0,
                    actual_offset: offset.0,
                },
            ));
        }

        // Drain all encrypted pages.
        for encrypted_page in encrypted_pages.chunks(self.span.page_length.length_with_overhead as usize) {
            // Check if there are still expected pages.
            if self.span.is_empty() {
                return Err(DataBackupRestoreError::ContractViolation(
                    DataBackupRestoreContractViolationCause::UnexpectedPage,
                ));
            }

            // Decrypt and decode page.
            //
            // Note: Decoding implicitly validates the length of the page, so we can skip doing this.
            let page = Page::decode(
                self.span.page_length,
                self.decryptor
                    .decrypt(&mut self.number, encrypted_page.to_vec())?,
            )?;

            // Update the offset and add the page data to the buffer.
            self.span
                .start
                .add(self.span.page_length.length_with_overhead as usize)
                .ok_or_else(|| {
                    DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::Other(
                        "Resulting page offset exceeds u64".to_owned(),
                    ))
                })?;
            self.buffer.add_data(&page);
        }
        Ok(())
    }

    /// Expect the reader to have consumed all pages.
    #[inline]
    pub(super) fn expect_consumed(self) -> Result<PageReaderCheckpoint, DataBackupRestoreError> {
        if !self.span.is_empty() {
            return Err(DataBackupRestoreError::InternalError(
                DataBackupRestoreInternalErrorCause::Other(format!(
                    "Pages left over to read, {:?}",
                    self.span
                )),
            ));
        }
        Ok(PageReaderCheckpoint {
            key: self.decryptor.dissolve(),
        })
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
            DataBackupDecodeErrorSource, DataBackupRestoreContractViolationCause, DataBackupRestoreError,
            DataBackupRestoreInternalErrorCause,
            cipher::{PageDecryptor, PageEncryptor, PageNumber},
            common::{Category, CategorySpan, Offset, Page, PageLength},
            task::restore::{PageBatch, PageDataBuffer, PageReader},
        },
        utils::test::ResultUnwrapErrorQuiet as _,
    };

    struct TestPageDataBuffer(Vec<u8>);
    impl PageDataBuffer for TestPageDataBuffer {
        fn add_data(&mut self, data: &[u8]) {
            self.0.extend_from_slice(data);
        }
    }

    fn key() -> DataBackupPageKey {
        DataBackupPageKey(chacha20::ChaCha20Poly1305::new(&[0_u8; 32].into()))
    }

    fn span_for<const LENGTH: u32>(offset: u64, page_count: u64) -> CategorySpan {
        let page_length = PageLength::new::<LENGTH>();
        CategorySpan {
            start: Offset(offset),
            end: Offset(offset + (u64::from(page_length.length_with_overhead) * page_count)),
            page_length,
        }
    }

    fn page_reader() -> PageReader<TestPageDataBuffer> {
        let span = span_for::<4>(0, 5);
        let max_batch_length = span.page_length.length_with_overhead * 2;
        PageReader {
            decryptor: PageDecryptor::new(key(), Category::UserData),
            number: PageNumber::new(),
            span,
            buffer: TestPageDataBuffer(vec![]),
            max_batch_length,
        }
    }

    #[test]
    fn buffer() {
        let mut reader = page_reader();
        reader.buffer = TestPageDataBuffer(vec![0, 1, 2, 3]);

        assert_eq!(&reader.buffer().0, &[0, 1, 2, 3]);
    }

    #[test]
    fn next_batch_with_invalid_span() {
        let mut reader = page_reader();
        reader.span = CategorySpan {
            start: Offset(1),
            end: Offset(0),
            page_length: PageLength::new::<4>(),
        };

        assert_matches!(
            reader.next_batch().unwrap_err_quiet(),
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::Other(_))
        );
    }

    #[test]
    fn next_batch_none() {
        let mut reader = page_reader();
        reader.span = CategorySpan {
            start: Offset(0),
            end: Offset(0),
            page_length: PageLength::new::<4>(),
        };

        assert_eq!(reader.next_batch().unwrap(), None);
    }

    #[rstest]
    // Cap of 2 pages is below the readers page span: batch is limited to the cap.
    #[case::partial_span(2, 2)]
    // Cap of 100 pages is above the readers page span: the batch spans the entire page span.
    #[case::full_span(100, 5)]
    fn next_batch_some(#[case] max_batch_pages: u32, #[case] expected_batch_pages: u32) {
        // Create a 5-page span reader
        let mut reader = page_reader();
        let page_length = reader.span.page_length.length_with_overhead;
        reader.max_batch_length = max_batch_pages * page_length;

        let expected_batch = Some(PageBatch {
            offset: Offset(0),
            length: expected_batch_pages * page_length,
        });

        // Gives us the next batch.
        assert_eq!(reader.next_batch().unwrap(), expected_batch);

        // Calling again gives us the same batch.
        assert_eq!(reader.next_batch().unwrap(), expected_batch);
    }

    #[test]
    fn add_pages_with_invalid_offset() {
        let mut reader = page_reader();

        assert_matches!(
            reader.add_pages(Offset(1337), b"").unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::UnexpectedPageOffset {
                    expected_offset: 0,
                    actual_offset: 1337,
                },
            )
        );
    }

    #[test]
    fn add_pages_while_span_consumed() {
        let mut reader = page_reader();
        reader.span = CategorySpan {
            start: Offset(24),
            end: Offset(24),
            page_length: PageLength::new::<4>(),
        };

        assert_matches!(
            reader.add_pages(Offset(24), b"omg").unwrap_err(),
            DataBackupRestoreError::ContractViolation(
                DataBackupRestoreContractViolationCause::UnexpectedPage,
            )
        );
    }

    #[test]
    fn add_pages_not_decryptable() {
        let mut reader = page_reader();

        assert_matches!(
            reader.add_pages(Offset(0), b"omg").unwrap_err(),
            DataBackupRestoreError::DecryptionFailed { name } => {
                assert_eq!(name, "Page");
            }
        );
    }

    #[rstest]
    #[case(Page::encode(PageLength::new::<3>(), b"omg")?, 3)]
    #[case(Page::encode(PageLength::new::<3>(), b"")?, 3)]
    fn add_pages_undersized_page_data(
        #[case] page: Vec<u8>,
        #[case] page_data_length: usize,
    ) -> anyhow::Result<()> {
        let mut reader = page_reader();

        let page = PageEncryptor::new(key(), Category::UserData).encrypt(&mut PageNumber::new(), page)?;
        assert_matches!(
            reader.add_pages(Offset(0), &page),
            Err(DataBackupRestoreError::DecodingFailed {
                source: DataBackupDecodeErrorSource::UnexpectedPageLength {
                    expected_length,
                    actual_length,
                },
                ..
            }) => {
                assert_eq!(expected_length, 4);
                assert_eq!(actual_length, page_data_length);
            }
        );

        Ok(())
    }

    #[test]
    fn add_pages_oversized_page_data() -> anyhow::Result<()> {
        let mut reader = page_reader();

        let page = PageEncryptor::new(key(), Category::UserData).encrypt(
            &mut PageNumber::new(),
            Page::encode(PageLength::new::<6>(), b"omgomg")?,
        )?;
        assert_matches!(
            reader.add_pages(Offset(0), &page).unwrap_err(),
            DataBackupRestoreError::DecryptionFailed { name } => {
                assert_eq!(name, "Page");
            }
        );

        Ok(())
    }

    #[rstest]
    fn add_pages(#[values(0, 1, 1337)] mut offset: u64) -> anyhow::Result<()> {
        let mut reader = page_reader();
        reader.span = span_for::<4>(offset, 3);
        reader.max_batch_length = reader.span.page_length.length_with_overhead * 2;
        let mut page_number = PageNumber::new();
        let page_encryptor = PageEncryptor::new(key(), Category::UserData);

        // Page #1.
        assert_eq!(
            reader.next_batch().unwrap(),
            Some(PageBatch {
                offset: Offset(offset),
                length: reader.max_batch_length,
            }),
        );
        {
            let page =
                page_encryptor.encrypt(&mut page_number, Page::encode(reader.span.page_length, b"MEOW")?)?;
            reader.add_pages(Offset(offset), &page)?;
            assert_eq!(&reader.buffer().0, &b"MEOW");
        }

        // Page #2.
        offset += u64::from(reader.span.page_length.length_with_overhead);
        assert_eq!(
            reader.next_batch().unwrap(),
            Some(PageBatch {
                offset: Offset(offset),
                length: reader.max_batch_length,
            }),
        );
        {
            let page =
                page_encryptor.encrypt(&mut page_number, Page::encode(reader.span.page_length, b"!")?)?;
            reader.add_pages(Offset(offset), &page)?;
            assert_eq!(&reader.buffer().0, &b"MEOW!");
        }

        // Page #3 (last one).
        offset += u64::from(reader.span.page_length.length_with_overhead);
        assert_eq!(
            reader.next_batch().unwrap(),
            Some(PageBatch {
                offset: Offset(offset),
                length: reader.span.page_length.length_with_overhead,
            }),
        );
        {
            let page =
                page_encryptor.encrypt(&mut page_number, Page::encode(reader.span.page_length, b"?")?)?;
            reader.add_pages(Offset(offset), &page)?;
            assert_eq!(&reader.buffer().0, &b"MEOW!?");
        }

        // Must be consumed now.
        assert_eq!(reader.next_batch().unwrap(), None);
        let _ = reader.expect_consumed()?;

        Ok(())
    }

    #[test]
    fn expect_consumed_while_pages_remaining() {
        let reader = page_reader();

        assert_matches!(
            reader.expect_consumed().unwrap_err_quiet(),
            DataBackupRestoreError::InternalError(DataBackupRestoreInternalErrorCause::Other(_))
        );
    }

    #[test]
    fn expect_consumed() {
        let mut reader = page_reader();
        reader.span = CategorySpan {
            start: Offset(24),
            end: Offset(24),
            page_length: PageLength::new::<4>(),
        };

        assert!(reader.expect_consumed().is_ok());
    }
}

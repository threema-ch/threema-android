package ch.threema.data.datatypes

/**
 * ID that uniquely identifies a specific poll in the local database.
 * Not to be confused with [ApiPollId]
 */
typealias LocalPollId = Int

/**
 * ID that identifies a specific poll within a conversation, at the protocol level, hex-encoded.
 *
 * Note that if this is converted to a Long or Ulong, then little-endian byte-order needs to be used.
 */
typealias ApiPollId = String

/**
 * ID that uniquely identifies a specific poll vote in the local database.
 * Not to be confused with [ApiPollChoiceId]
 */
typealias LocalPollChoiceId = Int

/**
 * ID that identifies a specific choice of a poll, at the protocol level.
 */
typealias ApiPollChoiceId = Int

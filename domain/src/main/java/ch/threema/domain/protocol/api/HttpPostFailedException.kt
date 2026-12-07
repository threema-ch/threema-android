package ch.threema.domain.protocol.api

import java.io.IOException

class HttpPostFailedException(
    responseCode: Int,
    responseBody: String,
) : IOException(
    if (responseBody.isBlank()) {
        "Failed with code $responseCode"
    } else {
        "Failed with code $responseCode: $responseBody"
    },
)

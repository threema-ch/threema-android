package ch.threema.android.serializers

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class UriSerializerTest {

    @Serializable
    data class Data(
        @Serializable(with = UriSerializer::class)
        val data: Uri,
    )

    @Test
    fun `serialize uri`() {
        val uriMock = mockk<Uri> {
            every { this@mockk.toString() } returns "foo:bar"
        }
        assertEquals(
            """{"data":"foo:bar"}""",
            Json.encodeToString(Data(data = uriMock)),
        )
    }

    @Test
    fun `deserialize uri`() {
        mockkStatic(Uri::parse) {
            val uriMock = mockk<Uri>()
            every { Uri.parse("foo:bar") } returns uriMock
            assertEquals(
                Data(data = uriMock),
                Json.decodeFromString("""{"data":"foo:bar"}"""),
            )
        }
    }
}

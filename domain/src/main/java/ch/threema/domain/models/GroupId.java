package ch.threema.domain.models;

import androidx.annotation.NonNull;
import ch.threema.base.ThreemaException;
import ch.threema.common.ByteArrayExtensionsKt;
import ch.threema.domain.protocol.csp.ProtocolDefines;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static ch.threema.common.ByteArrayExtensionsKt.toHexString;
import static ch.threema.common.JavaCompat.hexToByteArray;
import static ch.threema.common.SecureRandomExtensionsKt.generateRandomBytes;
import static ch.threema.common.SecureRandomExtensionsKt.secureRandom;

/**
 * Wrapper class for group IDs (consisting of 8 bytes, chosen by the group creator and not guaranteed
 * to be unique across multiple group creators).
 */
public class GroupId implements Serializable {

    private final byte[] value;

    public GroupId() {
        this.value = generateRandomBytes(secureRandom(), ProtocolDefines.GROUP_ID_LEN);
    }

    public GroupId(byte[] groupId) throws ThreemaException {
        if (groupId.length != ProtocolDefines.GROUP_ID_LEN)
            throw new ThreemaException("TM016");    /* Invalid group ID length */

        this.value = groupId;
    }

    public GroupId(byte[] data, int offset) {
        this.value = new byte[ProtocolDefines.GROUP_ID_LEN];
        System.arraycopy(data, offset, this.value, 0, ProtocolDefines.GROUP_ID_LEN);
    }

    public GroupId(long groupId) {
        this.value = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(groupId).array();
    }

    public GroupId(String groupId) {
        this.value = hexToByteArray(groupId);
    }

    public byte[] getGroupId() {
        return this.value;
    }

    @Override
    public String toString() {
        return toHexString(this.value);
    }

    /**
     * @return A <b>signed</b> LE representation of {@code value}
     * @see GroupId#toUnsignedNumberString
     */
    public long toLong() {
        return ByteArrayExtensionsKt.toLong(value, ByteOrder.LITTLE_ENDIAN);
    }

    /**
     * @return An <b>unsigned</b> LE representation of {@code value} as a String.
     */
    @NonNull
    public String toUnsignedNumberString() {
        final long signedLittleEndian = toLong();
        return Long.toUnsignedString(signedLittleEndian);
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == null)
            return false;
        if (obj == this)
            return true;
        if (obj.getClass() != this.getClass())
            return false;

        return Arrays.equals(this.value, ((GroupId) obj).value);
    }

    @Override
    public int hashCode() {
        /* group IDs are usually random, so just taking the first four bytes is fine */
        return this.value[0] << 24 | (this.value[1] & 0xFF) << 16 | (this.value[2] & 0xFF) << 8 | (this.value[3] & 0xFF);
    }
}

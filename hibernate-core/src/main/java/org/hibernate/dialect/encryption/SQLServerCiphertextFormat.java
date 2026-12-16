package org.hibernate.dialect.encryption;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

import org.hibernate.HibernateException;
import org.hibernate.Incubating;

import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static java.nio.charset.StandardCharsets.UTF_16LE;

/// ENCRYPTBYPASSPHRASE v2 stores a little-endian version and an IV in
/// the clear. Its encrypted header precedes Hibernate's random prefix.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class SQLServerCiphertextFormat extends CiphertextFormat {
	public static final SQLServerCiphertextFormat INSTANCE = new SQLServerCiphertextFormat();

	private static final int VERSION = 2;
	private static final int MAGIC = 0xbaadf00d;
	private static final int PREFIX = 8 + BLOCK_SIZE;

	private SQLServerCiphertextFormat() {
	}

	@Override
	public Charset charset() {
		return UTF_16LE;
	}

	@Override
	int ivOffset() {
		return HEADER_SIZE + Integer.BYTES;
	}

	@Override
	void writeHeader(ByteBuffer buffer) {
		buffer.putInt( VERSION );
	}

	@Override
	void checkHeader(ByteBuffer buffer) {
		if ( buffer.getInt( HEADER_SIZE ) != VERSION ) {
			throw invalid();
		}
	}

	@Override
	byte[] encode(byte[] value) {
		if ( value.length > 7911 ) {
			throw new HibernateException( "Encrypted value exceeds SQL Server's 8000-byte limit" );
		}
		return ByteBuffer.allocate( PREFIX + value.length ).order( LITTLE_ENDIAN )
				.putInt( MAGIC ).putShort( (short) 0 )
				.putShort( (short) (BLOCK_SIZE + value.length) )
				.put( randomBlock() ).put( value ).array();
	}

	@Override
	byte[] decode(byte[] value) {
		final var buffer = ByteBuffer.wrap( value ).order( LITTLE_ENDIAN );
		if ( value.length < PREFIX || buffer.getInt() != MAGIC
				|| buffer.getShort() != 0 || buffer.getShort() != value.length - 8 ) {
			throw invalid();
		}
		return Arrays.copyOfRange( value, PREFIX, value.length );
	}

	@Override
	byte[] aesKey(byte[] key) throws GeneralSecurityException {
		return MessageDigest.getInstance( "SHA-256" ).digest( Base64.getEncoder().encodeToString( key ).getBytes( UTF_16LE ) );
	}
}

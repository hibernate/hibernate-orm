package org.hibernate.dialect.encryption;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import org.hibernate.HibernateException;
import org.hibernate.Internal;

/// Operations for one version of a fixed set of mapped encryption contexts.
/// A caller supplies only the slot of the attribute and the bytes to process.
@Internal
public final class EncryptionOperations {
	private enum Operation { ENCRYPT, DECRYPT, INDEX }

	private static final MethodHandle APPLY;

	static {
		try {
			final var signature = MethodType.methodType( byte[].class, Operation.class, int.class, byte[].class );
			APPLY = MethodHandles.lookup().findVirtual( Crypto.class, "apply", signature );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private final MethodHandle apply;

	public EncryptionOperations(
			int version,
			CiphertextFormat format,
			byte[][] keys,
			byte[][] macKeys,
			byte[][] indexKeys
	) {
		apply = APPLY.bindTo( new Crypto( version, format, keys, macKeys, indexKeys ) );
	}

	public byte[] encrypt(int slot, byte[] value) {
		return invoke( Operation.ENCRYPT, slot, value );
	}

	public byte[] decrypt(int slot, byte[] stored) {
		return invoke( Operation.DECRYPT, slot, stored );
	}

	public byte[] index(int slot, byte[] value) {
		return invoke( Operation.INDEX, slot, value );
	}

	private byte[] invoke(Operation operation, int slot, byte[] value) {
		try {
			return (byte[]) apply.invokeExact( operation, slot, value );
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not invoke encryption operation", e );
		}
	}

	private static final class Crypto {
		private final CiphertextFormat format;
		private final int version;
		private final byte[][] keys;
		private final byte[][] macKeys;
		private final byte[][] indexKeys;

		private Crypto(int version, CiphertextFormat format, byte[][] keys, byte[][] macKeys, byte[][] indexKeys) {
			this.format = format;
			this.version = version;
			this.keys = keys;
			this.macKeys = macKeys;
			this.indexKeys = indexKeys;
		}

		private byte[] apply(Operation operation, int slot, byte[] value) {
			return switch ( operation ) {
				case ENCRYPT -> format.encrypt( value, keys[slot], macKeys[slot], version );
				case DECRYPT -> format.decrypt( value, keys[slot], macKeys[slot], version );
				case INDEX -> CiphertextFormat.hmac( value, indexKeys[slot] );
			};
		}
	}
}

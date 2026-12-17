package org.hibernate.encryption.internal;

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

	private final int version;
	private final MethodHandle apply;

	EncryptionOperations(int version, byte[][] keys, byte[][] macKeys, byte[][] indexKeys) {
		this.version = version;
		apply = APPLY.bindTo( new Crypto( version, keys, macKeys, indexKeys ) );
	}

	public int version() {
		return version;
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
		private final int version;
		private final byte[][] keys;
		private final byte[][] macKeys;
		private final byte[][] indexKeys;

		private Crypto(int version, byte[][] keys, byte[][] macKeys, byte[][] indexKeys) {
			this.version = version;
			this.keys = keys;
			this.macKeys = macKeys;
			this.indexKeys = indexKeys;
		}

		private byte[] apply(Operation operation, int slot, byte[] value) {
			return switch ( operation ) {
				case ENCRYPT -> Ciphertext.encrypt( value, keys[slot], macKeys[slot], version );
				case DECRYPT -> Ciphertext.decrypt( value, keys[slot], macKeys[slot], version );
				case INDEX -> Ciphertext.hmac( value, indexKeys[slot] );
			};
		}
	}
}

package org.hibernate.orm.test.util;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;

import org.hibernate.LockMode;
import org.hibernate.bytecode.spi.ByteCodeHelper;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.type.SerializationException;
import org.hibernate.type.descriptor.java.BooleanPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.DoublePrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.FloatPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.IntegerPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.LongPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.ShortPrimitiveArrayJavaType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * This is basically a test to assert the expectations of {@link org.hibernate.type.SerializableType}
 * in regards to deserializing bytes from second level caches.
 *
 * @author Steve Ebersole
 */
@BaseUnitTest
public class SerializationHelperTest {
	private ClassLoader original;
	private CustomClassLoader custom;

	@BeforeEach
	public void setUp() {
		original = Thread.currentThread().getContextClassLoader();
		custom = new CustomClassLoader( original );
		Thread.currentThread().setContextClassLoader( custom );
	}

	@AfterEach
	public void tearDown() throws Exception {
		Thread.currentThread().setContextClassLoader( original );
		custom = null;
	}

	@Test
	public void testSerializeDeserialize() throws Exception {
		Class<?> clazz = Thread.currentThread().getContextClassLoader().loadClass(
				"org.hibernate.orm.test.util.SerializableThing" );
		Object instance = clazz.getDeclaredConstructor().newInstance();

		// SerializableType.toBytes() logic, as called from SerializableType.disassemble()
		byte[] bytes = SerializationHelper.serialize( (Serializable) instance );

		// SerializableType.fromBytes() logic, as called from SerializableType.assemble
		//		NOTE : specifically we use Serializable.class.getClassLoader for the CL in many cases
		//			which are the problematic cases
		Object instance2 = SerializationHelper.deserialize( bytes, Serializable.class.getClassLoader() );

		assertEquals( instance.getClass(), instance2.getClass() );
		assertEquals( instance.getClass().getClassLoader(), instance2.getClass().getClassLoader() );
		assertEquals( custom, instance2.getClass().getClassLoader() );
	}

	@Test
	public void testSerDeserClassUnknownToCustomLoader() {
		Object instance = LockMode.OPTIMISTIC;
		assertSame(
			SerializationHelper.hibernateClassLoader(),
			instance.getClass().getClassLoader()
		);

		// SerializableType.toBytes() logic, as called from SerializableType.disassemble()
		byte[] bytes = SerializationHelper.serialize( (Serializable) instance );

		// SerializableType.fromBytes() logic, as called from SerializableType.assemble
		// NOTE : specifically we use custom so that LockType.class is not found
		//        until the 3rd loader (because loader1 == loader2, the custom classloader)
		Object instance2 = SerializationHelper.deserialize( bytes, custom );

		assertSame( instance.getClass(), instance2.getClass() );
		assertSame( instance.getClass().getClassLoader(), instance2.getClass().getClassLoader() );
	}


	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21481")
	public void testPrimitiveArrays() {
		assertArrayEquals( new int[] {1, 2}, readArray( IntegerPrimitiveArrayJavaType.INSTANCE, new int[] {1, 2} ) );
		assertArrayEquals( new long[] {1, 2}, readArray( LongPrimitiveArrayJavaType.INSTANCE, new long[] {1, 2} ) );
		assertArrayEquals( new short[] {1, 2}, readArray( ShortPrimitiveArrayJavaType.INSTANCE, new short[] {1, 2} ) );
		assertArrayEquals( new double[] {1, 2}, readArray( DoublePrimitiveArrayJavaType.INSTANCE, new double[] {1, 2} ) );
		assertArrayEquals( new float[] {1, 2}, readArray( FloatPrimitiveArrayJavaType.INSTANCE, new float[] {1, 2} ) );
		assertArrayEquals( new boolean[] {true, false}, readArray( BooleanPrimitiveArrayJavaType.INSTANCE, new boolean[] {true, false} ) );
		assertArrayEquals( new int[0], readArray( IntegerPrimitiveArrayJavaType.INSTANCE, new int[0] ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21481")
	public void testPrimitiveArraysRejectOtherClasses() {
		final List<JavaType<?>> javaTypes = List.of(
				IntegerPrimitiveArrayJavaType.INSTANCE,
				LongPrimitiveArrayJavaType.INSTANCE,
				ShortPrimitiveArrayJavaType.INSTANCE,
				DoublePrimitiveArrayJavaType.INSTANCE,
				FloatPrimitiveArrayJavaType.INSTANCE,
				BooleanPrimitiveArrayJavaType.INSTANCE
		);
		for ( Serializable content : List.of( new ReadTracker(), new ReadTracker[] {new ReadTracker()} ) ) {
			final byte[] bytes = SerializationHelper.serialize( content );
			for ( var javaType : javaTypes ) {
				ReadTracker.read = false;
				assertThrows( SerializationException.class, () -> javaType.wrap( bytes, null ) );
				assertFalse( ReadTracker.read );
			}
		}
	}

	private static <T> T readArray(JavaType<T> javaType, T array) {
		return javaType.wrap( SerializationHelper.serialize( (Serializable) array ), null );
	}

	public static class ReadTracker implements Serializable {
		private static boolean read;

		@Serial
		private void readObject(ObjectInputStream in) {
			read = true;
		}
	}

	public static class CustomClassLoader extends ClassLoader {
		public CustomClassLoader(ClassLoader parent) {
			super( parent );
		}

		public Class<?> loadClass(String name) throws ClassNotFoundException {
			if ( name.equals( "org.hibernate.LockMode" ) ) {
				throw new ClassNotFoundException( "Could not find "+ name );
			}
			if ( ! name.equals( "org.hibernate.orm.test.util.SerializableThing" ) ) {
				return getParent().loadClass( name );
			}

			Class<?> c = findLoadedClass( name );
			if ( c != null ) {
				return c;
			}

			InputStream is = this.getResourceAsStream( name.replace( '.', '/' ) + ".class" );
			if ( is == null ) {
				throw new ClassNotFoundException( name + " not found" );
			}

			try {
				byte[] bytecode = ByteCodeHelper.readByteCode( is );
				return defineClass( name, bytecode, 0, bytecode.length );
			}
			catch( Throwable t ) {
				throw new ClassNotFoundException( name + " not found", t );
			}
		}
	}
}

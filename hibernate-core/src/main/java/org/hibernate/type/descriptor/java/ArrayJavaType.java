package org.hibernate.type.descriptor.java;

import java.io.Serializable;
import java.sql.SQLException;
import java.util.Collection;

import org.hibernate.HibernateException;
import org.hibernate.SharedSessionContract;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.BinaryStream;
import org.hibernate.engine.jdbc.internal.ArrayBackedBinaryStream;
import org.hibernate.internal.build.AllowReflection;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.spi.TypeConfiguration;

import static java.lang.reflect.Array.newInstance;
import static org.hibernate.internal.util.ReflectHelper.arrayClass;
import static org.hibernate.type.internal.JavaSerializationHelper.checkRead;
import static org.hibernate.type.internal.JavaSerializationHelper.checkWrite;

/**
 * Descriptor for {@code T[]} handling.
 *
 * @author Christian Beikov
 * @author Jordan Gigov
 */
@AllowReflection
public class ArrayJavaType<T> extends AbstractArrayJavaType<T[], T> {

	public ArrayJavaType(BasicType<T> baseDescriptor) {
		this( baseDescriptor.getJavaTypeDescriptor() );
	}

	public ArrayJavaType(JavaType<T> baseDescriptor) {
		super( arrayClass( baseDescriptor.getJavaTypeClass() ),
				baseDescriptor,
				new ArrayMutabilityPlan<>( baseDescriptor ) );
	}

	@Override
	public BasicType<?> resolveType(
			TypeConfiguration typeConfiguration,
			Dialect dialect,
			BasicType<T> elementType,
			ColumnTypeInformation columnTypeInformation,
			JdbcTypeIndicators stdIndicators) {
		if ( stdIndicators.isLob() ) {
			final Class<?> javaTypeClass = getJavaTypeClass();
			if ( javaTypeClass == Byte[].class ) {
				return typeConfiguration.getBasicTypeRegistry().resolve(
						ByteArrayJavaType.INSTANCE,
						ByteArrayJavaType.INSTANCE.getRecommendedJdbcType( stdIndicators )
				);
			}
			if ( javaTypeClass == Character[].class ) {
				return typeConfiguration.getBasicTypeRegistry().resolve(
						CharacterArrayJavaType.INSTANCE,
						CharacterArrayJavaType.INSTANCE.getRecommendedJdbcType( stdIndicators )
				);
			}
		}
		final var elementTypeJavaType = elementType.getJavaTypeDescriptor();
		final var elementJavaTypeClass = elementTypeJavaType.getJavaTypeClass();
		if ( elementType instanceof BasicPluralType<?, ?>
				|| elementJavaTypeClass != null
					&& elementJavaTypeClass.isArray()
					&& elementJavaTypeClass != byte[].class ) {
			// No support for nested arrays, except for byte[][]
			return null;
		}
		final ArrayJavaType<T> arrayJavaType;
		if ( getElementJavaType() == elementTypeJavaType ) {
			arrayJavaType = this;
		}
		else {
			arrayJavaType = new ArrayJavaType<>( elementTypeJavaType );
			// Register the array type as that will be resolved in the next step
			typeConfiguration.getJavaTypeRegistry().addDescriptor( arrayJavaType );
		}
		final var valueConverter = elementType.getValueConverter();
		return valueConverter == null
				? resolveType( typeConfiguration, arrayJavaType, elementType, columnTypeInformation, stdIndicators )
				: createTypeUsingConverter( typeConfiguration, elementType, columnTypeInformation, stdIndicators, valueConverter );
	}

	@Override
	public String extractLoggableRepresentation(T[] value) {
		if ( value == null ) {
			return "null";
		}
		int iMax = value.length - 1;
		if ( iMax == -1 ) {
			return "[]";
		}
		final var sb = new StringBuilder();
		sb.append( '[' );
		for ( int i = 0; ; i++ ) {
			sb.append( getElementJavaType().extractLoggableRepresentation( value[i] ) );
			if ( i == iMax ) {
				return sb.append( ']' ).toString();
			}
			sb.append( ", " );
		}
	}

	@Override
	public boolean areEqual(Object[] one, Object[] another) {
		if ( one == null && another == null ) {
			return true;
		}
		if ( one == null || another == null ) {
			return false;
		}
		if ( one.length != another.length ) {
			return false;
		}
		int l = one.length;
		for ( int i = 0; i < l; i++ ) {
			final var elementJavaType = getElementJavaType();
			if ( !elementJavaType.areEqual(
					// Horrible hack around the fact that java.sql.Timestamps
					// can be represented as instances of java.util.Date
					// (Why do we even allow this? We deprecated java.sql stuff!)
					elementJavaType.cast( elementJavaType.coerce( one[i] ) ),
					elementJavaType.cast( elementJavaType.coerce( another[i] ) ) ) ) {
				return false;
			}
		}
		return true;
	}

	@Override
	public int extractHashCode(T[] value) {
		if ( value == null ) {
			return 0;
		}
		int result = 1;
		for ( T element : value ) {
			result = 31 * result + ( element == null ? 0 : getElementJavaType().extractHashCode( element ) );
		}
		return result;
	}

	@Override
	public String toString(T[] value) {
		if ( value == null ) {
			return null;
		}
		final StringBuilder sb = new StringBuilder();
		sb.append( '{' );
		String glue = "";
		for ( T v : value ) {
			sb.append( glue );
			if ( v == null ) {
				sb.append( "null" );
				glue = ",";
				continue;
			}
			sb.append( '"' );
			final String valstr = getElementJavaType().toString( v );
			// using replaceAll is a shorter, but much slower way to do this
			for (int i = 0, len = valstr.length(); i < len; i ++ ) {
				char c = valstr.charAt( i );
				// Surrogate pairs. This is how they're done.
				if (c == '\\' || c == '"') {
					sb.append( '\\' );
				}
				sb.append( c );
			}
			sb.append( '"' );
			glue = ",";
		}
		sb.append( '}' );
		return sb.toString();
	}

	@Override
	public T[] fromString(CharSequence charSequence) {
		if ( charSequence == null ) {
			return null;
		}
		final var lst = new java.util.ArrayList<String>();
		StringBuilder sb = null;
		char lastChar = charSequence.charAt( charSequence.length() - 1 );
		char firstChar = charSequence.charAt( 0 );
		if ( firstChar != '{' || lastChar != '}' ) {
			throw new IllegalArgumentException( "Cannot parse given string into array of strings. First and last character must be { and }" );
		}
		int len = charSequence.length();
		boolean inquote = false;
		for ( int i = 1; i < len; i ++ ) {
			char c = charSequence.charAt( i );
			if ( c == '"' ) {
				if (inquote) {
					lst.add( sb.toString() );
				}
				else {
					sb = new StringBuilder();
				}
				inquote = !inquote;
				continue;
			}
			else if ( !inquote ) {
				if ( Character.isWhitespace( c ) ) {
					continue;
				}
				else if ( c == ',' ) {
					// treat no-value between commas to mean null
					if ( sb == null ) {
						lst.add( null );
					}
					else {
						sb = null;
					}
					continue;
				}
				else {
					// i + 4, because there has to be a comma or closing brace after null
					if ( i + 4 < len
							&& charSequence.charAt( i ) == 'n'
							&& charSequence.charAt( i + 1 ) == 'u'
							&& charSequence.charAt( i + 2 ) == 'l'
							&& charSequence.charAt( i + 3 ) == 'l') {
						lst.add( null );
						i += 4;
						continue;
					}
					if (i + 1 == len) {
						break;
					}
					throw new IllegalArgumentException( "Cannot parse given string into array of strings."
														+ " Outside of quote, but neither whitespace, comma, array end, nor null found." );
				}
			}
			else if ( c == '\\' && i + 2 < len && (charSequence.charAt( i + 1 ) == '\\' || charSequence.charAt( i + 1 ) == '"')) {
				c = charSequence.charAt( ++i );
			}
			// If there is ever a null-pointer here, the if-else logic before is incomplete
			sb.append( c );
		}
		//noinspection unchecked
		final var result = (T[]) newInstance( getElementJavaType().getJavaTypeClass(), lst.size() );
		for ( int i = 0; i < result.length; i ++ ) {
			if ( lst.get( i ) != null ) {
				result[i] = getElementJavaType().fromString( lst.get( i ) );
			}
		}
		return result;
	}

	@Override
	public <X> X unwrap(T[] value, Class<X> type, WrapperOptions options) {
		if ( value == null ) {
			return null;
		}

		if ( type.isInstance( value ) ) {
			return type.cast( value );
		}
		else if ( type == byte[].class ) {
			return type.cast( toBytes( value, options ) );
		}
		else if ( type == BinaryStream.class ) {
			return type.cast( new ArrayBackedBinaryStream( toBytes( value, options ) ) );
		}
		else if ( type.isArray() ) {
		final var preferredJavaTypeClass = type.getComponentType();
			final var unwrapped = (Object[]) newInstance( preferredJavaTypeClass, value.length );
			for ( int i = 0; i < value.length; i++ ) {
				unwrapped[i] = getElementJavaType().unwrap( value[i], preferredJavaTypeClass, options );
			}
			return type.cast( unwrapped );
		}

		throw unknownUnwrap( type );
	}

	@Override
	public <X> T[] wrap(X value, WrapperOptions options) {
		if ( value == null ) {
			return null;
		}

		if ( value instanceof java.sql.Array array ) {
			try {
				//noinspection unchecked
				value = (X) array.getArray();
			}
			catch ( SQLException ex ) {
				// This basically shouldn't happen unless you've lost connection to the database.
				throw new HibernateException( ex );
			}
		}

		if ( value instanceof Object[] array ) {
			return wrapObjectArray( value, array, options );
		}
		else if ( value instanceof byte[] bytes ) {
			return fromBytes( bytes, options );
		}
		else if ( value instanceof BinaryStream binaryStream ) {
			// When the value is a BinaryStream,
			// this is a deserialization request
			return fromBytes( binaryStream.getBytes(), options );
		}
		else if ( value instanceof Collection<?> collection ) {
			return wrapCollection( collection, options );
		}
		else if ( getElementJavaType().isInstance( value ) ) {
			// Support binding a single element as a parameter value
			return wrapSingleElement( value, options );
		}

		throw unknownWrap( value.getClass() );
	}

	private T[] wrapCollection(Collection<?> collection, WrapperOptions options) {
		final var arrayClass = getJavaTypeClass();
		final var elementJavaType = getElementJavaType();
		final var wrapped = newArray( arrayClass, elementJavaType, collection.size() );
		int i = 0;
		for ( Object element : collection ) {
			wrapped[i++] = elementJavaType.wrap( element, options );
		}
		return wrapped;
	}

	private < X> T[] wrapSingleElement(X value, WrapperOptions options) {
		final var arrayClass = getJavaTypeClass();
		final var elementJavaType = getElementJavaType();
		final var wrapped = newArray( arrayClass, elementJavaType, 1 );
		wrapped[0] = elementJavaType.wrap( value, options );
		return wrapped;
	}

	private <X> T[] wrapObjectArray(X value, Object[] array, WrapperOptions options) {
		final var arrayClass = getJavaTypeClass();
		final var elementJavaType = getElementJavaType();
		final var wrapped = newArray( arrayClass, elementJavaType, array.length );
		// I suppose this code was there as an optimization,
		// but it doesn't really look necessary to me
//		if ( elementJavaType.getJavaTypeClass()
//				.isAssignableFrom( value.getClass().getComponentType() ) ) {
//			for ( int i = 0; i < array.length; i++) {
//				wrapped[i] = elementJavaType.cast( array[i] );
//			}
//		}
//		else {
		for ( int i = 0; i < array.length; i++ ) {
			wrapped[i] = elementJavaType.wrap( array[i], options );
		}
//		}
		return wrapped;
	}

	private static <T> T[] newArray(Class<T[]> arrayClass, JavaType<T> elementJavaType, int length) {
		return arrayClass.cast( newInstance( elementJavaType.getJavaTypeClass(), length ) );
	}

	private byte[] toBytes(T[] array, WrapperOptions options) {
		if ( array.getClass().getComponentType().isEnum() ) {
			final byte[] bytes = new byte[array.length];
			for (int i = 0; i < array.length; i++ ) {
				final T value = array[i];
				// encode null enum value as -1
				bytes[i] = value == null ? -1 : (byte) ((Enum<?>) value).ordinal();
			}
			return bytes;

		}
		else {
			// byte[] can only be requested if the value should be serialized
			checkWrite( this, array, options );
			return SerializationHelper.serialize( array );
		}
	}

	private T[] fromBytes(byte[] bytes, WrapperOptions options) {
		final var elementClass = getElementJavaType().getJavaTypeClass();
		final var arrayClass = getJavaTypeClass();
		if ( elementClass.isEnum() ) {
			final var enumConstants = elementClass.getEnumConstants();
			final var array = newArray( arrayClass, getElementJavaType(), bytes.length );
			for (int i = 0; i < bytes.length; i++ ) {
				// null enum value was encoded as -1
				array[i] = bytes[i] == -1 ? null : enumConstants[bytes[i]];
			}
			return array;
		}
		else {
			// When the value is a byte[], this is a deserialization request
			checkRead( this, options );
			return arrayClass.cast( SerializationHelper.deserialize( bytes ) );
		}
	}

	// Methods required to support Horrible hack around the fact
	// that java.sql.Timestamps in an array can be represented as
	// instances of java.util.Date (Why do we even allow this?)

	@Override
	public T[] deepCopy(Object value) {
		final var mutabilityPlan =
				(ArrayMutabilityPlan<T>)
						super.getMutabilityPlan();
		return mutabilityPlan.deepCopy( (Object[]) value );
	}

	@Override
	public boolean isEqual(Object one, Object another) {
		return areEqual( (Object[]) one, (Object[]) another );
	}

	@AllowReflection
	private static class ArrayMutabilityPlan<T> implements MutabilityPlan<T[]> {

		private final Class<T> componentClass;
		private final MutabilityPlan<T> componentPlan;
		private final Class<T[]> arrayClass;
		private final JavaType<T> baseDescriptor;

		public ArrayMutabilityPlan(JavaType<T> baseDescriptor) {
			this.baseDescriptor = baseDescriptor;
			this.componentClass = baseDescriptor.getJavaTypeClass();
			this.componentPlan = baseDescriptor.getMutabilityPlan();
			this.arrayClass = arrayClass( componentClass );
		}

		@Override
		public boolean isMutable() {
			return true;
		}

		@Override
		public T[] deepCopy(Object[] value) {
			if ( value == null ) {
				return null;
			}
			else {
				final var copy = arrayClass.cast( newInstance( componentClass, value.length ) );
				for ( int i = 0; i < value.length; i++ ) {
					copy[i] = componentPlan.deepCopy(
							// Horrible hack around the fact that java.sql.Timestamps
							// can be represented as instances of java.util.Date
							// (Why do we even allow this? We deprecated java.sql stuff!)
							baseDescriptor.cast( baseDescriptor.coerce( value[i] ) ) );
				}
				return copy;
			}
		}

		@Override
		public Serializable disassemble(T[] value, SharedSessionContract session) {
			return deepCopy( value );
		}

		@Override
		public T[] assemble(Serializable cached, SharedSessionContract session) {
			//noinspection unchecked
			return deepCopy( (T[]) cached );
		}

	}
}

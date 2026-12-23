package org.hibernate.type.internal;

import java.io.Serializable;

import org.hibernate.HibernateException;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.ArrayJavaType;
import org.hibernate.type.descriptor.java.BasicPluralJavaType;
import org.hibernate.type.descriptor.java.BooleanPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.DoublePrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.FloatPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.IntegerPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.LongPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.SerializableJavaType;
import org.hibernate.type.descriptor.java.ShortPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.spi.BasicCollectionJavaType;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import jakarta.annotation.Nullable;

import static org.hibernate.boot.BootLogging.BOOT_LOGGER;

/// Support for [MappingSettings#JAVA_SERIALIZATION].
///
/// @author Steve Ebersole
public final class JavaSerializationHelper {
	private JavaSerializationHelper() {
	}

	/// Determines whether values of a basic mapping are stored using Java serialization.
	///
	/// @param inAggregate whether the value is part of a JSON, XML, or struct aggregate
	///
	/// @return the type which is serialized, that is, the type of the value after applying
	///         any converter, or the type of its elements, or `null` if Java serialization
	///         is not used
	public static @Nullable JavaType<?> findSerializedType(BasicValue.Resolution<?> resolution, boolean inAggregate) {
		return findSerializedType( getStoredJavaType( resolution ), resolution.getJdbcType(), inAggregate );
	}

	/// The Java type of the value after applying any converter.
	public static JavaType<?> getStoredJavaType(BasicValue.Resolution<?> resolution) {
		if ( resolution.getLegacyResolvedBasicType() instanceof SharedGenericBasicType<?> shared ) {
			var storage = shared.getStorageMapping();
			while ( storage instanceof SharedGenericBasicType<?> nested ) {
				storage = nested.getStorageMapping();
			}
			final var storageConverter = storage.getValueConverter();
			return storageConverter == null ? storage.getJdbcJavaType() : storageConverter.getRelationalJavaType();
		}
		final var converter = resolution.getValueConverter();
		// For an array or collection with converted elements, only the converter has the converted type
		return converter == null
				? resolution.getRelationalJavaType()
				: converter.getRelationalJavaType();
	}

	private static @Nullable JavaType<?> findSerializedType(
			JavaType<?> relationalJavaType,
			JdbcType jdbcType,
			boolean inAggregate) {
		// The physical type is not significant: JSON, for example, might be stored in a BLOB
		final int typeCode = jdbcType.getDefaultSqlTypeCode();
		if ( isBinary( typeCode ) ) {
			return isSerializedAsBinary( relationalJavaType ) ? relationalJavaType : null;
		}
		else if ( jdbcType instanceof ArrayJdbcType arrayJdbcType ) {
			return relationalJavaType instanceof BasicPluralJavaType<?> pluralJavaType
					? findSerializedType(
							pluralJavaType.getElementJavaType(),
							arrayJdbcType.getElementJdbcType(),
							inAggregate || typeCode == SqlTypes.JSON_ARRAY || typeCode == SqlTypes.XML_ARRAY
					)
					: null;
		}
		else {
			// Outside of aggregates, a serialized value can't be bound to a character type
			return inAggregate && isCharacter( typeCode ) && isSerializedAsString( relationalJavaType )
					? relationalJavaType
					: null;
		}
	}

	private static boolean isCharacter(int typeCode) {
		return switch ( typeCode ) {
			case SqlTypes.CHAR, SqlTypes.NCHAR, SqlTypes.VARCHAR, SqlTypes.NVARCHAR,
					SqlTypes.LONGVARCHAR, SqlTypes.LONGNVARCHAR, SqlTypes.LONG32VARCHAR, SqlTypes.LONG32NVARCHAR,
					SqlTypes.CLOB, SqlTypes.MATERIALIZED_CLOB, SqlTypes.NCLOB, SqlTypes.MATERIALIZED_NCLOB -> true;
			default -> false;
		};
	}

	/// Whether the string form of values of the given type contains serialized state.
	private static boolean isSerializedAsString(JavaType<?> javaType) {
		return javaType instanceof SerializableJavaType
			|| javaType instanceof BasicPluralJavaType<?> pluralJavaType
				&& isSerializedAsString( pluralJavaType.getElementJavaType() );
	}

	/// Appends the [encoded string form][JavaType#appendEncodedString] of a value which is sent
	/// to the database.
	///
	/// @throws HibernateException if this requires Java serialization, which is disallowed
	public static <T> void appendEncodedString(
			JavaType<T> javaType,
			SqlAppender appender,
			T value,
			WrapperOptions options) {
		if ( isSerializedAsString( javaType ) ) {
			checkWrite( javaType, value, options );
		}
		javaType.appendEncodedString( appender, value );
	}

	/// Obtains the [string form][JavaType#toString] of a value which is sent to the database.
	///
	/// @throws HibernateException if this requires Java serialization, which is disallowed
	public static <T> String toString(JavaType<T> javaType, T value, WrapperOptions options) {
		if ( isSerializedAsString( javaType ) ) {
			checkWrite( javaType, value, options );
		}
		return javaType.toString( value );
	}

	/// Reads the [encoded string form][JavaType#fromEncodedString] of a value coming from the database.
	///
	/// @throws HibernateException if this requires Java serialization, which is disallowed
	public static <T> T fromEncodedString(
			JavaType<T> javaType,
			CharSequence string,
			int start,
			int end,
			WrapperOptions options) {
		if ( isSerializedAsString( javaType ) ) {
			checkRead( javaType, options );
		}
		return javaType.fromEncodedString( string, start, end );
	}

	private static boolean isBinary(int typeCode) {
		return switch ( typeCode ) {
			case SqlTypes.BINARY, SqlTypes.VARBINARY, SqlTypes.LONGVARBINARY, SqlTypes.LONG32VARBINARY,
					SqlTypes.BLOB, SqlTypes.MATERIALIZED_BLOB,
					// Serializable values are handled as VARBINARY by ObjectJdbcType
					SqlTypes.JAVA_OBJECT -> true;
			default -> false;
		};
	}

	private static boolean isSerializedAsBinary(JavaType<?> javaType) {
		if ( javaType instanceof ArrayJavaType<?> arrayJavaType ) {
			// arrays of enums have their own binary format
			return !arrayJavaType.getElementJavaType().getJavaTypeClass().isEnum();
		}
		return javaType instanceof SerializableJavaType
			|| javaType instanceof BasicCollectionJavaType
			|| javaType instanceof BooleanPrimitiveArrayJavaType
			|| javaType instanceof ShortPrimitiveArrayJavaType
			|| javaType instanceof IntegerPrimitiveArrayJavaType
			|| javaType instanceof LongPrimitiveArrayJavaType
			|| javaType instanceof FloatPrimitiveArrayJavaType
			|| javaType instanceof DoublePrimitiveArrayJavaType;
	}

	/// Called before a value is serialized to be sent to the database.
	///
	/// @throws HibernateException if Java serialization is disallowed
	public static void checkWrite(JavaType<?> javaType, Object value, WrapperOptions options) {
		check( javaType, value, options );
	}

	/// Called before a value coming from the database is deserialized.
	///
	/// @throws HibernateException if Java serialization is disallowed
	public static void checkRead(JavaType<?> javaType, WrapperOptions options) {
		check( javaType, null, options );
	}

	private static void check(JavaType<?> javaType, Object value, WrapperOptions options) {
		if ( options != null ) {
			switch ( options.getJavaSerializationHandling() ) {
				case DISALLOW ->
						throw new HibernateException( "Value of type '" + typeName( javaType, value )
								+ "' cannot be converted because it requires Java serialization, which is disallowed"
								+ " (use another mapping, or set '" + MappingSettings.JAVA_SERIALIZATION
								+ "' to 'allow' or 'warn'). This conversion uses Java serialization; "
								+ "consider a JavaType with nonserialized conversion and compatible JDBC mapping, "
								+ "or an attribute converter to a supported nonserialized type. "
								+ "ALLOW/WARN permit the representation rather than eliminate serialization." );
				case WARN -> {
					final String typeName = typeName( javaType, value );
					if ( options.registerJavaSerializedType( typeName ) ) {
						BOOT_LOGGER.javaSerializationOfValue( typeName, MappingSettings.JAVA_SERIALIZATION );
					}
				}
				case ALLOW -> {
				}
			}
		}
	}

	private static String typeName(JavaType<?> javaType, Object value) {
		// A value of an unrecognized type is handled as Serializable, which says nothing about its type
		return value != null && javaType.getJavaTypeClass() == Serializable.class
				? value.getClass().getTypeName()
				: javaType.getTypeName();
	}
}

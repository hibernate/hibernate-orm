package org.hibernate.type.internal;

import java.io.Serializable;

import org.hibernate.HibernateException;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.ArrayJavaType;
import org.hibernate.type.descriptor.java.BooleanPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.DoublePrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.FloatPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.IntegerPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.LongPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.SerializableJavaType;
import org.hibernate.type.descriptor.java.ShortPrimitiveArrayJavaType;
import org.hibernate.type.descriptor.java.spi.BasicCollectionJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import static org.hibernate.boot.BootLogging.BOOT_LOGGER;

/// Support for [MappingSettings#JAVA_SERIALIZATION].
///
/// @author Steve Ebersole
public final class JavaSerializationHelper {
	private JavaSerializationHelper() {
	}

	/// Whether values of the given Java type are stored using Java serialization
	/// when they are mapped to the given JDBC type.
	///
	/// @param relationalJavaType the Java type of the value after applying any converter
	public static boolean isStoredSerialized(JavaType<?> relationalJavaType, JdbcType jdbcType) {
		// The physical type is not significant: JSON, for example, might be stored in a BLOB
		return isBinary( jdbcType.getDefaultSqlTypeCode() )
			&& isSerializedAsBinary( relationalJavaType );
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
								+ "' to 'allow' or 'warn')" );
				case WARN -> {
					if ( options.getTypeConfiguration().registerJavaSerializedType( javaType.getTypeName() ) ) {
						BOOT_LOGGER.javaSerializationOfValue( typeName( javaType, value ),
								MappingSettings.JAVA_SERIALIZATION );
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

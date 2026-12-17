package org.hibernate.dialect.type.spi;

import org.hibernate.SPI;
import org.hibernate.dialect.type.internal.OracleBooleanJdbcType;
import org.hibernate.dialect.type.internal.OracleBlobJdbcType;
import org.hibernate.dialect.type.internal.OracleClobJdbcType;
import org.hibernate.dialect.type.internal.OracleEnumJdbcType;
import org.hibernate.dialect.type.internal.OracleJdbcHelper;
import org.hibernate.dialect.type.internal.OracleJsonArrayJdbcTypeConstructor;
import org.hibernate.dialect.type.internal.OracleNClobJdbcType;
import org.hibernate.dialect.type.internal.OracleJsonJdbcType;
import org.hibernate.dialect.type.internal.OracleOrdinalEnumJdbcType;
import org.hibernate.dialect.type.internal.OracleOsonArrayJdbcTypeConstructor;
import org.hibernate.dialect.type.internal.OracleOsonJdbcType;
import org.hibernate.dialect.type.internal.OracleReflectionStructJdbcType;
import org.hibernate.dialect.type.internal.OracleXmlArrayJdbcTypeConstructor;
import org.hibernate.dialect.type.internal.OracleXmlJdbcType;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeConstructor;
import org.hibernate.type.descriptor.jdbc.TimestampUtcAsJdbcTimestampJdbcType;

import static org.hibernate.SPI.Role.USE;

/// Access to Hibernate's stock Oracle JDBC type descriptors.
///
/// When contributing types from
/// [org.hibernate.dialect.Dialect#contributeTypes(org.hibernate.boot.model.TypeContributions, org.hibernate.service.ServiceRegistry)],
/// register each result with the matching JDBC descriptor or constructor
/// operation. Test [#isDriverUsable(ServiceRegistry)] before requesting a
/// driver-backed result and test [#isOsonAvailable(ServiceRegistry)] before
/// contributing the OSON descriptors.
///
/// @since 8.0
/// @author Steve Ebersole
@SPI(USE)
public final class OracleJdbcTypes {
	/// A plain timestamp written and read using a UTC calendar.
	private static final JdbcType UTC_TIMESTAMP = new TimestampUtcAsJdbcTimestampJdbcType() {
		@Override
		public int getDdlTypeCode() {
			return SqlTypes.TIMESTAMP;
		}
	};

	private OracleJdbcTypes() {
	}

	/// Oracle requires a plain timestamp for an audit primary key when the
	/// preferred mapping would produce a timestamp with time zone.
	///
	/// @since 8.1
	public static JdbcType instantAuditKeyType(JdbcType preferredType, TimeZoneSupport timeZoneSupport) {
		return switch ( preferredType.getDdlTypeCode() ) {
			case SqlTypes.TIMESTAMP_WITH_TIMEZONE -> UTC_TIMESTAMP;
			case SqlTypes.TIMESTAMP_UTC -> timeZoneSupport == TimeZoneSupport.NATIVE ? UTC_TIMESTAMP : preferredType;
			default -> preferredType;
		};
	}

	/// Obtain Oracle's pre-23 boolean descriptor.
	public static JdbcType booleanType() {
		return OracleBooleanJdbcType.INSTANCE;
	}

	/// Obtain Oracle's `CLOB` descriptor, which binds values exceeding the
	/// maximum `VARCHAR2` bind size as `CLOB`.
	public static JdbcType clob() {
		return OracleClobJdbcType.DEFAULT;
	}

	/// Obtain Oracle's materialized `CLOB` descriptor, which binds strings
	/// exceeding the maximum `VARCHAR2` bind size as temporary LOB.
	public static JdbcType materializedClob() {
		return OracleClobJdbcType.MATERIALIZED;
	}

	/// Obtain Oracle's `NCLOB` descriptor, which binds values exceeding the
	/// maximum `NVARCHAR2` bind size as temporary LOB.
	public static JdbcType nclob() {
		return OracleNClobJdbcType.DEFAULT;
	}

	/// Obtain Oracle's materialized `NCLOB` descriptor, which binds strings
	/// exceeding the maximum `NVARCHAR2` bind size as temporary LOB.
	public static JdbcType materializedNClob() {
		return OracleNClobJdbcType.MATERIALIZED;
	}

	/// Obtain Oracle's `BLOB` descriptor, which binds values exceeding the
	/// maximum `RAW` bind size as `BLOB`.
	public static JdbcType blob() {
		return OracleBlobJdbcType.DEFAULT;
	}

	/// Obtain Oracle's materialized `BLOB` descriptor, which binds bytes
	/// exceeding the maximum `RAW` bind size as temporary LOB.
	public static JdbcType materializedBlob() {
		return OracleBlobJdbcType.MATERIALIZED;
	}

	/// Obtain Oracle's XML descriptor.
	public static JdbcType xml() {
		return OracleXmlJdbcType.INSTANCE;
	}

	/// Obtain Oracle's XML-array type constructor.
	public static JdbcTypeConstructor xmlArrayConstructor() {
		return OracleXmlArrayJdbcTypeConstructor.INSTANCE;
	}

	/// Obtain the reflection-based Oracle structured descriptor used when the
	/// Oracle JDBC classes are unavailable to Hibernate's class loader.
	public static JdbcType reflectionStruct() {
		return OracleReflectionStructJdbcType.INSTANCE;
	}

	/// Obtain Oracle's native JSON descriptor.
	public static JdbcType nativeJson() {
		return OracleJsonJdbcType.INSTANCE;
	}

	/// Obtain Oracle's native JSON-array type constructor.
	public static JdbcTypeConstructor nativeJsonArrayConstructor() {
		return OracleJsonArrayJdbcTypeConstructor.NATIVE_INSTANCE;
	}

	/// Obtain Oracle's BLOB-backed JSON-array type constructor.
	public static JdbcTypeConstructor blobJsonArrayConstructor() {
		return OracleJsonArrayJdbcTypeConstructor.BLOB_INSTANCE;
	}

	/// Obtain Oracle's OSON descriptor.
	public static JdbcType oson() {
		return OracleOsonJdbcType.INSTANCE;
	}

	/// Obtain Oracle's OSON-array type constructor.
	public static JdbcTypeConstructor osonArrayConstructor() {
		return OracleOsonArrayJdbcTypeConstructor.INSTANCE;
	}

	/// Obtain Oracle's named string-enum descriptor.
	public static JdbcType enumType() {
		return OracleEnumJdbcType.INSTANCE;
	}

	/// Obtain Oracle's named ordinal-enum descriptor.
	public static JdbcType ordinalEnumType() {
		return OracleOrdinalEnumJdbcType.INSTANCE;
	}

	/// Determine whether Oracle JDBC classes are visible through the supplied
	/// service registry.
	public static boolean isDriverUsable(ServiceRegistry serviceRegistry) {
		return OracleJdbcHelper.isUsable( serviceRegistry );
	}

	/// Determine whether the Oracle OSON extension is visible through the
	/// supplied service registry.
	public static boolean isOsonAvailable(ServiceRegistry serviceRegistry) {
		return OracleJdbcHelper.isOsonAvailable( serviceRegistry );
	}

	/// Create the driver-backed Oracle structured descriptor.
	///
	/// Call this method only when [#isDriverUsable(ServiceRegistry)] returns
	/// `true`.
	public static JdbcType driverStruct(ServiceRegistry serviceRegistry) {
		return OracleJdbcHelper.getStructJdbcType( serviceRegistry );
	}

	/// Create the driver-backed Oracle array type constructor.
	///
	/// Call this method only when [#isDriverUsable(ServiceRegistry)] returns
	/// `true`.
	public static JdbcTypeConstructor driverArrayConstructor(ServiceRegistry serviceRegistry) {
		return OracleJdbcHelper.getArrayJdbcTypeConstructor( serviceRegistry );
	}

	/// Create the driver-backed Oracle nested-table type constructor.
	///
	/// Call this method only when [#isDriverUsable(ServiceRegistry)] returns
	/// `true`.
	public static JdbcTypeConstructor driverNestedTableConstructor(ServiceRegistry serviceRegistry) {
		return OracleJdbcHelper.getNestedTableJdbcTypeConstructor( serviceRegistry );
	}
}

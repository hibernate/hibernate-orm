package org.hibernate.type.descriptor.jdbc;

import org.hibernate.metamodel.mapping.JdbcMapping;

import java.nio.charset.StandardCharsets;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.type.spi.OracleJdbcTypes;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.PrimitiveByteArrayJavaType;

/**
 * Specialized type mapping for {@code JSON} and the BLOB SQL data type for Oracle.
 *
 * @author Christian Beikov
 */
public class OracleJsonBlobJdbcType extends JsonJdbcType {

	@Override
	public JdbcMapping getRawJsonStringMapping() {
		return getClass() == OracleJsonBlobJdbcType.class && getEmbeddableMappingType() == null
				? createRawJsonStringMapping() : null;
	}

	/**
	 * Singleton access
	 */
	public static final OracleJsonBlobJdbcType INSTANCE = new OracleJsonBlobJdbcType( null );

	protected OracleJsonBlobJdbcType(EmbeddableMappingType embeddableMappingType) {
		super( embeddableMappingType );
	}

	@Override
	public int getJdbcTypeCode() {
		return SqlTypes.BLOB;
	}

	@Override
	public int getDdlTypeCode() {
		return SqlTypes.BLOB;
	}

	@Override
	public String toString() {
		return "JsonBlobJdbcType";
	}

	@Override
	public String getCheckCondition(String columnName, JavaType<?> javaType, BasicValueConverter<?, ?> converter, Dialect dialect) {
		return columnName + " is json";
	}

	@Override
	public AggregateJdbcType resolveAggregateJdbcType(
			EmbeddableMappingType mappingType,
			String sqlType,
			RuntimeModelCreationContext creationContext) {
		return new OracleJsonBlobJdbcType( mappingType );
	}

	@Override
	public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
		// The serialized JSON is bound like any other materialized BLOB,
		// which takes care of the size limit of byte binds and the parameter context
		final ValueBinder<byte[]> bytesBinder =
				OracleJdbcTypes.materializedBlob().getBinder( PrimitiveByteArrayJavaType.INSTANCE );
		return new BasicBinder<>( javaType, this ) {
			private byte[] toBytes(X value, WrapperOptions options) {
				return OracleJsonBlobJdbcType.this.toString(
						value,
						getJavaType(),
						options
				).getBytes( StandardCharsets.UTF_8 );
			}

			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				doBind( st, value, index, options, ParameterContext.OTHER );
			}

			@Override
			protected void doBind(
					PreparedStatement st,
					X value,
					int index,
					WrapperOptions options,
					ParameterContext context) throws SQLException {
				bytesBinder.bind( st, toBytes( value, options ), index, options, context );
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				bytesBinder.bind( st, toBytes( value, options ), name, options );
			}
		};
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
		return new BasicExtractor<>( javaType, this ) {
			@Override
			protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options) throws SQLException {
				return fromString( rs.getBytes( paramIndex ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return fromString( statement.getBytes( index ), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return fromString( statement.getBytes( name ), options );
			}

			private X fromString(byte[] json, WrapperOptions options) throws SQLException {
				if ( json == null ) {
					return null;
				}
				return OracleJsonBlobJdbcType.this.fromString(
						new String( json, StandardCharsets.UTF_8 ),
						getJavaType(),
						options
				);
			}
		};
	}
}

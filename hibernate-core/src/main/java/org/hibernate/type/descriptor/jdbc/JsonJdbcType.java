package org.hibernate.type.descriptor.jdbc;

import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.internal.RawJsonStringMapping;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.hibernate.SPI;
import org.hibernate.Internal;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.spi.JsonGeneratingVisitor;
import org.hibernate.type.format.StringJsonDocumentReader;
import org.hibernate.type.format.StringJsonDocumentWriter;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.USE;

/// JDBC descriptor for `JSON` and the JSON SQL data type. Provider subclasses
/// may refine serialization while retaining aggregate mapping semantics.
///
/// @author Christian Beikov
/// @author Emmanuel Jannetti
@SPI({ USE, IMPLEMENT })
public class JsonJdbcType implements AggregateJdbcType {

	/// A raw-document mapping, or null when this descriptor has not established support.
	@Internal
	public JdbcMapping getRawJsonStringMapping() {
		return getClass() == JsonJdbcType.class && getEmbeddableMappingType() == null
				? createRawJsonStringMapping() : null;
	}

	/// Factory for descriptors whose String endpoints preserve raw documents.
	protected final JdbcMapping createRawJsonStringMapping() {
		return new RawJsonStringMapping( this );
	}
	/**
	 * Singleton access
	 */
	public static final JsonJdbcType INSTANCE = new JsonJdbcType( null );

	private final EmbeddableMappingType embeddableMappingType;

	/// Create a prototype or mapping-specific JSON descriptor.
	@SPI(IMPLEMENT)
	protected JsonJdbcType(EmbeddableMappingType embeddableMappingType) {
		this.embeddableMappingType = embeddableMappingType;
	}

	@Override
	public int getJdbcTypeCode() {
		return SqlTypes.VARCHAR;
	}

	@Override
	public int getDefaultSqlTypeCode() {
		return SqlTypes.JSON;
	}

	@Override
	public String toString() {
		return "JsonJdbcType";
	}

	@Override
	public <T> JdbcLiteralFormatter<T> getJdbcLiteralFormatter(JavaType<T> javaType) {
		// No literal support for now
		return null;
	}

	@Override
	public AggregateJdbcType resolveAggregateJdbcType(
			EmbeddableMappingType mappingType,
			String sqlType,
			RuntimeModelCreationContext creationContext) {
		return new JsonJdbcType( mappingType );
	}

	@Override
	public EmbeddableMappingType getEmbeddableMappingType() {
		return embeddableMappingType;
	}

	protected <X> X fromString(String string, JavaType<X> javaType, WrapperOptions options)
			throws SQLException {
		if ( string == null ) {
			return null;
		}
		if ( embeddableMappingType != null ) {
			return JsonHelper.deserialize(
					embeddableMappingType,
					new StringJsonDocumentReader(string),
					javaType.getJavaTypeClass() != Object[].class,
					options
			);
		}
		return options.getJsonFormatMapper().fromString( string, javaType, options );
	}

	@Override
	public Object createJdbcValue(Object domainValue, WrapperOptions options)
			throws SQLException {
		assert embeddableMappingType != null;
		final var writer = new StringJsonDocumentWriter();
		try {
			JsonGeneratingVisitor.INSTANCE.visit( embeddableMappingType, domainValue, options, writer );
			return writer.getJson();
		}
		catch (IOException e) {
			throw new SQLException( e );
		}
	}

	@Override
	public Object[] extractJdbcValues(Object rawJdbcValue, WrapperOptions options)
			throws SQLException {
		assert embeddableMappingType != null;
		return JsonHelper.deserialize( embeddableMappingType,
				new StringJsonDocumentReader( (String) rawJdbcValue ), false, options );
	}

	protected <X> String toString(X value, JavaType<X> javaType, WrapperOptions options) {
		if ( embeddableMappingType != null ) {
			try {
				final var writer = new StringJsonDocumentWriter();
				JsonGeneratingVisitor.INSTANCE.visit( embeddableMappingType, value, options, writer );
				return writer.getJson();
			}
			catch (IOException e) {
				throw new RuntimeException("Failed to serialize JSON mapping", e );
			}
		}
		return options.getJsonFormatMapper().toString( value, javaType, options );
	}

	@Override
	public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
		return new BasicBinder<>( javaType, this ) {
			@Override
			protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
					throws SQLException {
				st.setString( index, JsonJdbcType.this.toString( value, getJavaType(), options ) );
			}

			@Override
			protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
					throws SQLException {
				st.setString( name, JsonJdbcType.this.toString( value, getJavaType(), options ) );
			}
		};
	}

	@Override
	public <X> ValueExtractor<X> getExtractor(JavaType<X> javaType) {
		return new BasicExtractor<>( javaType, this ) {
			@Override
			protected X doExtract(ResultSet rs, int paramIndex, WrapperOptions options)
					throws SQLException {
				return fromString( rs.getString( paramIndex ), getJavaType(), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, int index, WrapperOptions options)
					throws SQLException {
				return fromString( statement.getString( index ), getJavaType(), options );
			}

			@Override
			protected X doExtract(CallableStatement statement, String name, WrapperOptions options)
					throws SQLException {
				return fromString( statement.getString( name ), getJavaType(), options );
			}

		};
	}
}

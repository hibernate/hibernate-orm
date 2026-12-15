package org.hibernate.dialect.type.internal;

import org.hibernate.metamodel.mapping.JdbcMapping;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;
import org.hibernate.type.descriptor.jdbc.JsonJdbcType;

/**
 * @author Christian Beikov
 */
public class MySQLCastingJsonJdbcType extends JsonJdbcType {

	@Override
	public JdbcMapping getRawJsonStringMapping() {
		return getClass() == MySQLCastingJsonJdbcType.class && getEmbeddableMappingType() == null
				? createRawJsonStringMapping() : null;
	}

	/**
	 * Singleton access
	 */
	public static final JsonJdbcType INSTANCE = new MySQLCastingJsonJdbcType( null );

	public MySQLCastingJsonJdbcType(EmbeddableMappingType embeddableMappingType) {
		super( embeddableMappingType );
	}

	@Override
	public AggregateJdbcType resolveAggregateJdbcType(
			EmbeddableMappingType mappingType,
			String sqlType,
			RuntimeModelCreationContext creationContext) {
		return new MySQLCastingJsonJdbcType( mappingType );
	}

	@Override
	public void appendWriteExpression(
			String writeExpression,
			@Nullable Size size,
			SqlAppender appender,
			Dialect dialect) {
		appender.append( "cast(" );
		appender.append( writeExpression );
		appender.append( " as json)" );
	}

	@Override
	public boolean isWriteExpressionTyped(Dialect dialect) {
		return true;
	}
}

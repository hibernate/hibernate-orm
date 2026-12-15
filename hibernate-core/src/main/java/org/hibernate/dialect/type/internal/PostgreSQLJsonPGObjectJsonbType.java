package org.hibernate.dialect.type.internal;

import org.hibernate.metamodel.mapping.JdbcMapping;

import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;

/**
 * @author Christian Beikov
 */
public class PostgreSQLJsonPGObjectJsonbType extends AbstractPostgreSQLJsonPGObjectType {

	@Override
	public JdbcMapping getRawJsonStringMapping() {
		return getClass() == PostgreSQLJsonPGObjectJsonbType.class && getEmbeddableMappingType() == null
				? createRawJsonStringMapping() : null;
	}

	public PostgreSQLJsonPGObjectJsonbType() {
		this( null, true );
	}
	protected PostgreSQLJsonPGObjectJsonbType(EmbeddableMappingType embeddableMappingType, boolean jsonb) {
		super( embeddableMappingType, jsonb );
	}

	@Override
	public AggregateJdbcType resolveAggregateJdbcType(
			EmbeddableMappingType mappingType,
			String sqlType,
			RuntimeModelCreationContext creationContext) {
		return new PostgreSQLJsonPGObjectJsonbType( mappingType, true );
	}
}

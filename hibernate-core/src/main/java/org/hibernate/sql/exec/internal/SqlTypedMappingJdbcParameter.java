package org.hibernate.sql.exec.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.sql.ast.spi.query.expression.SqlTypedExpression;

/**
 * @author Steve Ebersole
 */
public class SqlTypedMappingJdbcParameter extends AbstractJdbcParameter implements SqlTypedExpression {

	private final SqlTypedMapping sqlTypedMapping;

	public SqlTypedMappingJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping) {
		super( sqlTypedMapping.getJdbcMapping() );
		this.sqlTypedMapping = sqlTypedMapping;
	}

	public SqlTypedMappingJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping, @Nullable Integer parameterId) {
		super( sqlTypedMapping.getJdbcMapping(), parameterId );
		this.sqlTypedMapping = sqlTypedMapping;
	}

	@Override
	public SqlTypedMapping getSqlTypedMapping() {
		return sqlTypedMapping;
	}

	@Override
	public JdbcParameterBinder withParameterContext(ParameterContext context) {
		return createContextualBinder( context );
	}
}

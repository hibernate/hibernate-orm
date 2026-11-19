package org.hibernate.sql.exec.internal;

import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.metamodel.mapping.JdbcMapping;

/**
 * @author Steve Ebersole
 */
public class JdbcParameterImpl extends AbstractJdbcParameter {

	public JdbcParameterImpl(JdbcMapping jdbcMapping) {
		super( jdbcMapping );
	}

	public JdbcParameterImpl(JdbcMapping jdbcMapping, Integer parameterId) {
		super( jdbcMapping, parameterId );
	}

	@Override
	public JdbcParameterBinder withParameterContext(ParameterContext context) {
		return createContextualBinder( context );
	}
}

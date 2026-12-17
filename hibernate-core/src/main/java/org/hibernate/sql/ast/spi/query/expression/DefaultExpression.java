package org.hibernate.sql.ast.spi.query.expression;

import org.hibernate.metamodel.mapping.JdbcMapping;

/// The SQL keyword DEFAULT in a column assignment.
public final class DefaultExpression extends SelfRenderingSqlFragmentExpression {
	public DefaultExpression(JdbcMapping type) {
		super( "default", type );
	}
}

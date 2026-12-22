package org.hibernate.sql.exec.internal;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;

/**
 * Standard insert operation
 *
 * @author Steve Ebersole
 */
public class JdbcOperationQueryInsertImpl
		extends AbstractJdbcOperationQueryInsert
		implements JdbcOperationQueryMutation {
	private final boolean rowCountParameter;

	public JdbcOperationQueryInsertImpl(
			String sql,
			List<JdbcParameterBinder> parameterBinders,
			Set<String> affectedTableNames) {
		this( sql, parameterBinders, affectedTableNames, null );
	}

	public JdbcOperationQueryInsertImpl(
			String sql,
			List<JdbcParameterBinder> parameterBinders,
			Set<String> affectedTableNames,
			String uniqueConstraintNameThatMayFail) {
		super( sql, parameterBinders, affectedTableNames, uniqueConstraintNameThatMayFail );
		rowCountParameter = false;
	}

	public JdbcOperationQueryInsertImpl(
			String sql,
			List<JdbcParameterBinder> parameterBinders,
			Set<String> affectedTableNames,
			Map<JdbcParameter, JdbcParameterBinding> appliedParameters,
			String uniqueConstraintNameThatMayFail) {
		this( sql, parameterBinders, affectedTableNames, appliedParameters, uniqueConstraintNameThatMayFail, false );
	}

	public JdbcOperationQueryInsertImpl(
			String sql,
			List<JdbcParameterBinder> parameterBinders,
			Set<String> affectedTableNames,
			Map<JdbcParameter, JdbcParameterBinding> appliedParameters,
			String uniqueConstraintNameThatMayFail,
			boolean rowCountParameter
	) {
		super( sql, parameterBinders, affectedTableNames, appliedParameters, uniqueConstraintNameThatMayFail );
		this.rowCountParameter = rowCountParameter;
	}

	@Override
	public boolean returnsRowCountViaParameter() {
		return rowCountParameter;
	}
}

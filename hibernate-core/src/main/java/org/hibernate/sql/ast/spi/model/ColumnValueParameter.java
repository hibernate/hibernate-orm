package org.hibernate.sql.ast.spi.model;

import jakarta.annotation.Nonnull;

import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.ParameterContext;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/// Parameter descriptor specific to mutations.
/// It exposes metadata about the parameter.
///
/// [!NOTE]
/// > Especially note the [usage][#getUsage] - we track parameters separately for
/// > [assignments][ParameterUsage#SET] and [restrictions][ParameterUsage#RESTRICT]
/// > to allow different values in each clause.  E.g.
/// > ````
/// update ...
/// set col = newValue
/// where col = oldValue
/// ````
///
/// The JDBC-parameter methods declared by this class are its provider-facing
/// contract. Provider code should invoke these methods directly and must not
/// depend on the internal superclass used to share implementation inside
/// Hibernate.
///
/// @author Steve Ebersole
public class ColumnValueParameter extends SqlTypedMappingJdbcParameter {
	private final ColumnReference columnReference;
	private final ParameterUsage usage;
	private final ParameterContext parameterContext;

	public ColumnValueParameter(ColumnReference columnReference, ParameterUsage usage) {
		this( columnReference, usage, new SqlTypedMappingImpl( columnReference.getJdbcMapping() ) );
	}

	public ColumnValueParameter(ColumnReference columnReference, ParameterUsage usage, SqlTypedMapping mapping) {
		this( columnReference, usage, mapping, ParameterContext.OTHER );
	}

	private ColumnValueParameter(
			ColumnReference columnReference,
			ParameterUsage usage,
			SqlTypedMapping mapping,
			ParameterContext parameterContext
	) {
		super( mapping );
		this.columnReference = columnReference;
		this.usage = usage;
		this.parameterContext = parameterContext;
	}

	public ColumnValueParameter(ColumnReference columnReference) {
		this( columnReference, ParameterUsage.SET );
	}

	@Nonnull
	@Override
	public ColumnReference getColumnReference() {
		return columnReference;
	}

	public ParameterUsage getUsage() {
		return usage;
	}

	/// The context in which this parameter was rendered into the SQL statement.
	/// This is [ParameterContext#OTHER], unless a SQL AST translator rendered the
	/// parameter as direct column value and registered the parameter returned by
	/// [#withParameterContext(ParameterContext)] as binder.
	///
	/// @since 8.0
	@Incubating(since = "8.0")
	public ParameterContext getParameterContext() {
		return parameterContext;
	}

	/// Returns this parameter if it already has the given context,
	/// or otherwise a copy of this parameter with the given context.
	///
	/// @since 8.0
	@Incubating(since = "8.0")
	@Override
	public ColumnValueParameter withParameterContext(ParameterContext parameterContext) {
		return this.parameterContext == parameterContext
				? this
				: new ColumnValueParameter( columnReference, usage, getSqlTypedMapping(), parameterContext );
	}

	@Override
	protected void bindParameterValue(
			JdbcMapping jdbcMapping,
			PreparedStatement statement,
			Object bindValue,
			int startPosition,
			ExecutionContext executionContext) throws SQLException {
		//noinspection unchecked
		jdbcMapping.getJdbcValueBinder()
				.bind( statement, bindValue, startPosition, executionContext.getSession(), parameterContext );
	}

	/// The binder for this parameter.
	///
	/// @since 8.0
	@Override
	public JdbcParameterBinder getParameterBinder() {
		return this;
	}

	/// The identifier of this parameter, which is always `null` for a column
	/// value parameter.
	///
	/// @since 8.0
	@Override
	public @Nullable Integer getParameterId() {
		return null;
	}

	/// The JDBC mapping of the referenced column.
	///
	/// @since 8.0
	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return columnReference.getJdbcMapping();
	}

	/// Accept the SQL AST walker as this parameter.
	///
	/// @since 8.0
	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitParameter( this );
	}

	@Override
	public String toString() {
		return "ColumnValueParameter(" + columnReference.getColumnExpression() + " : " + usage.name() + ")";
	}
}

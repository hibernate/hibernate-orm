package org.hibernate.query.sqm.mutation.internal;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import org.hibernate.MappingException;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.id.insert.Binder;
import org.hibernate.id.insert.InsertGeneratedIdentifierDelegate;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

/// A single-row query insert executed by the entity's generated identifier
/// delegate. The source may be a VALUES tuple or one row of a staging table.
@SuppressWarnings("removal") // The query insert and Binder contract still lives on InsertGeneratedIdentifierDelegate.
public final class GeneratedIdentifierInsert {
	private final EntityPersister target;
	private final InsertGeneratedIdentifierDelegate delegate;
	private final JdbcOperationQueryMutation insert;
	private final String sql;

	public GeneratedIdentifierInsert(EntityPersister target, JdbcOperationQueryMutation insert) {
		if ( !( target.getInsertDelegate() instanceof InsertGeneratedIdentifierDelegate identifierDelegate ) ) {
			throw new MappingException( "No query insert delegate for generated identifier of " + target.getEntityName() );
		}
		this.target = target;
		this.delegate = identifierDelegate;
		this.insert = insert;
		this.sql = delegate.prepareIdentifierGeneratingInsert( insert.getSqlString() );
	}

	/// Translate just one tuple, retaining its original parameter binders and
	/// column mappings. Never modify the SQL AST shared by the cached plan.
	public static GeneratedIdentifierInsert forRow(
			EntityPersister target,
			InsertSelectStatement insert,
			Values row,
			JdbcParameterBindings bindings,
			ExecutionContext context
	) {
		final var single = new InsertSelectStatement( insert.getTargetTable(), insert.getMutationTarget() );
		single.addTargetColumnReferences( insert.getTargetColumns() );
		single.setValuesList( List.of( row ) );
		final var factory = target.getFactory();
		final var operation = factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, single ) )
				.translate( bindings, context.getQueryOptions() );
		return new GeneratedIdentifierInsert( target, operation );
	}

	public String getSql() {
		return sql;
	}

	public Object execute(JdbcParameterBindings bindings, ExecutionContext context) {
		// Implicit values such as the changeset may precede the row parameter.
		final var values = delegate.performInsertReturning( sql, context.getSession(), new Binder() {
			@Override
			public void bindValues(PreparedStatement statement) throws SQLException {
				int position = 1;
				for ( var binder : insert.getParameterBinders() ) {
					binder.bindParameterValue( statement, position++, bindings, context );
				}
			}

			@Override
			public Object getEntity() {
				return null;
			}
		} );
		return values.getGeneratedValue( target.getIdentifierMapping() );
	}
}

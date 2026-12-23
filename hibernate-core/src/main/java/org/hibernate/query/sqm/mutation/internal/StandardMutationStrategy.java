package org.hibernate.query.sqm.mutation.internal;

import org.hibernate.internal.util.MutableObject;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandler;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandlerBuildResult;
import org.hibernate.query.sqm.mutation.spi.SqmMultiTableMutationStrategy;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.update.SqmUpdateStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;

/// Common dispatch for the built-in strategies. Keep the SQM overloads as
/// extension points for Hibernate Reactive.
public interface StandardMutationStrategy extends SqmMultiTableMutationStrategy {
	@Override
	default MultiTableHandlerBuildResult buildHandler(
			SqmDeleteOrUpdateStatement<?> statement,
			DomainParameterXref xref,
			DomainQueryExecutionContext context
	) {
		final var firstBindings = new MutableObject<JdbcParameterBindings>();
		final var handler = statement instanceof SqmDeleteStatement<?> delete
				? buildHandler( delete, xref, context, firstBindings )
				: buildHandler( (SqmUpdateStatement<?>) statement, xref, context, firstBindings );
		return new MultiTableHandlerBuildResult( handler, firstBindings.get() );
	}

	MultiTableHandler buildHandler(
			SqmDeleteStatement<?> delete,
			DomainParameterXref xref,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings
	);

	default MultiTableHandler buildHandler(
			SqmUpdateStatement<?> update,
			DomainParameterXref xref,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings
	) {
		final var translation = MutationTranslation.translate( update, xref, context );
		final var direct = translation.directUpdate( context, firstBindings );
		return direct != null ? direct : buildMultiTableUpdateHandler( translation, context, firstBindings );
	}

	MultiTableHandler buildMultiTableUpdateHandler(
			MutationTranslation translation,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings
	);
}

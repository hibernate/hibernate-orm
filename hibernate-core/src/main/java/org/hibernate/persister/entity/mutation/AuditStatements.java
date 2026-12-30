package org.hibernate.persister.entity.mutation;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.Column;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.changesetId;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.addInsertSelection;

/// Expressions and mutations shared by the audit statements of one changeset.
class AuditStatements {
	final BulkStatement statement;
	private final @Nullable String timestampFunction;
	private final SharedSessionContractImplementor session;

	AuditStatements(
			@Nonnull BulkStatement statement,
			@Nullable String timestampFunction,
			@Nonnull SharedSessionContractImplementor session
	) {
		this.statement = statement;
		this.timestampFunction = timestampFunction;
		this.session = session;
	}

	@Nullable
	static String timestampFunction(
			@Nonnull SessionFactoryImplementor factory,
			@Nonnull AuditMapping mapping,
			@Nonnull String role
	) {
		final var dialect = factory.getJdbcServices().getDialect();
		return factory.getChangesetCoordinator().useServerTimestamp( dialect )
				? TemporalPreservationGuard.currentInstantExpression(
						dialect,
						mapping.getJdbcMapping(),
						factory.getSessionFactoryOptions().isTemporalPreservationEnabled(),
						"the changeset of " + role
				)
				: null;
	}

	@Nonnull
	static Predicate matchingKey(
			@Nonnull List<Column> columns,
			@Nonnull NamedTableReference row,
			@Nonnull List<? extends Expression> key
	) {
		final var restrictions = new Predicate[key.size()];
		for ( int i = 0; i < key.size(); i++ ) {
			restrictions[i] = equal( columns.get( i ).reference( row ), key.get( i ) );
		}
		return and( restrictions );
	}

	@Nonnull
	Expression value(@Nonnull SelectableMapping mapping) {
		final var id = timestampFunction == null ? session.getCurrentChangesetIdentifier() : null;
		return changesetId( statement, timestampFunction, id, mapping );
	}

	@Nonnull
	Expression modificationType(@Nonnull ModificationType type, @Nonnull SelectableMapping mapping) {
		return statement.cast( statement.parameter( type, mapping.getJdbcMapping() ), mapping );
	}

	@Nonnull
	UpdateStatement closeRows(
			@Nonnull NamedTableReference audit,
			@Nonnull SelectableMapping end,
			@Nonnull Predicate restriction
	) {
		return new UpdateStatement(
				audit,
				List.of( new Assignment( column( audit, end ), value( end ) ) ),
				restriction
		);
	}

	void copyColumns(
			@Nonnull InsertSelectStatement insert,
			@Nonnull NamedTableReference target,
			@Nonnull NamedTableReference source,
			@Nonnull List<Column> columns,
			@Nonnull SelectableMapping changeset
	) {
		for ( var column : columns ) {
			addInsertSelection( insert, column.reference( target ), column.reference( source ) );
		}
		addInsertSelection( insert, column( target, changeset ), value( changeset ) );
	}
}

package org.hibernate.persister.entity.mutation;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.AuditedTable;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.Column;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.Changes;
import org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.Logged;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkAuditMapping.references;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.greaterThan;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.persister.entity.mutation.EntityBulkChangeSupport.changesetId;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.addInsertSelection;

/// Expressions and predicates shared by the entity and collection audit
/// statements for one changeset. All statements share the parameter bindings.
final class BulkAuditChangeset {
	private final EntityBulkAuditSupport log;
	private final Changes changes;
	private final @Nullable String timestampFunction;
	private final @Nullable Object id;
	final BulkAuditMapping mapping;
	final BulkStatement statement;

	BulkAuditChangeset(EntityBulkAuditSupport log, Changes changes, SharedSessionContractImplementor session) {
		this.log = log;
		this.changes = changes;
		mapping = log.mapping();
		final var audit = castNonNull( log.getRootPersister().getEntityAuditSupport() );
		timestampFunction = audit.getCurrentTimestampFunctionName();
		id = timestampFunction == null ? session.getCurrentChangesetIdentifier() : null;
		statement = log.newStatement();
	}

	Expression value(SelectableMapping mapping) {
		return changesetId( statement, timestampFunction, id, mapping );
	}

	Expression modificationType(ModificationType type, SelectableMapping mapping) {
		return statement.cast( statement.parameter( type, mapping.getJdbcMapping() ), mapping );
	}

	Predicate logged(List<? extends Expression> key, Logged kind) {
		return log.logged( statement, key, changes, kind );
	}

	UpdateStatement closeRows(NamedTableReference audit, SelectableMapping end, Predicate restriction) {
		return new UpdateStatement(
				audit,
				List.of( new Assignment( column( audit, end ), value( end ) ) ),
				restriction
		);
	}

	/// Copies rows to the audit table. An optional secondary table takes its key
	/// from the identifier table even when the secondary table has no row.
	InsertSelectStatement copyRows(
			AuditedTable audit,
			QuerySpec select,
			List<ColumnReference> key,
			NamedTableReference source,
			@Nullable Expression modificationType
	) {
		final var target = table( audit.auditTableName(), InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		insert.setSourceSelectStatement( select );
		for ( int i = 0; i < key.size(); i++ ) {
			addInsertSelection( insert, audit.keyColumns().get( i ).reference( target ), key.get( i ) );
		}
		copyColumns( insert, target, source, audit.copiedColumns(), audit.changesetIdMapping() );
		if ( modificationType != null ) {
			addInsertSelection( insert, column( target, castNonNull( audit.modificationTypeMapping() ) ), modificationType );
		}
		return insert;
	}

	void copyColumns(
			InsertSelectStatement insert,
			NamedTableReference target,
			NamedTableReference source,
			List<Column> columns,
			SelectableMapping changeset
	) {
		for ( var column : columns ) {
			addInsertSelection( insert, column.reference( target ), column.reference( source ) );
		}
		addInsertSelection( insert, column( target, changeset ), value( changeset ) );
	}

	/// Restricts rows to those whose key the current table holds.
	Predicate exists(List<? extends Expression> key, AuditedTable table) {
		final var current = table( table.tableName(), "c" );
		return statement.exists( statement.from( current ), matchingKey( table, current, key ) );
	}

	static Predicate matchingKey(AuditedTable table, NamedTableReference row, List<? extends Expression> key) {
		final var restrictions = new Predicate[key.size()];
		for ( int i = 0; i < key.size(); i++ ) {
			restrictions[i] = equal( table.keyColumns().get( i ).reference( row ), key.get( i ) );
		}
		return and( restrictions );
	}

	/// Restricts rows to those of entities whose last root audit row of an earlier
	/// changeset records their removal.
	Predicate lastRowRemoved(List<? extends Expression> key, AuditedTable rootTable) {
		final var type = castNonNull( rootTable.modificationTypeMapping() );
		final var last = table( rootTable.auditTableName(), "o" );
		final var lastKey = references( last, rootTable.keyColumns() );
		final var deleted = statement.parameter( ModificationType.DEL, type.getJdbcMapping() );
		return statement.exists(
				statement.from( last ),
				and(
						equal( column( last, type ), deleted ),
						matchingKey( rootTable, last, key ),
						lastEarlierRow( rootTable, last, lastKey )
				)
		);
	}

	/// The audit row immediately preceding the changeset being written.
	Predicate lastEarlierRow(AuditedTable table, NamedTableReference row, List<ColumnReference> key) {
		final var revision = table.changesetIdMapping();
		return and(
				notEqual( column( row, revision ), value( revision ) ),
				noLaterRow( table, row, key, true )
		);
	}

	/// The latest root audit row already tells us whether the entity was
	/// deleted. Only a table without a modification type needs to look it up.
	Predicate notPreviouslyRemoved(AuditedTable table, NamedTableReference source, List<ColumnReference> key) {
		final var type = table.modificationTypeMapping();
		return type == null
				? not( lastRowRemoved( key, mapping.rootTable( table ) ) )
				: notEqual( column( source, type ), statement.parameter( ModificationType.DEL, type.getJdbcMapping() ) );
	}

	Predicate noLaterRow(
			AuditedTable table,
			NamedTableReference source,
			List<ColumnReference> key,
			boolean excludeCurrent
	) {
		final var revision = table.changesetIdMapping();
		final var later = table( table.auditTableName(), "n" );
		final var laterRevision = column( later, revision );
		var restriction = and(
				matchingKey( table, later, key ),
				greaterThan( laterRevision, column( source, revision ) )
		);
		if ( excludeCurrent ) {
			restriction = and( restriction, notEqual( laterRevision, value( revision ) ) );
		}
		return not( statement.exists( statement.from( later ), restriction ) );
	}
}

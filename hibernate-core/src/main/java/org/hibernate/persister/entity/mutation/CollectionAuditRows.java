package org.hibernate.persister.entity.mutation;

import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.Internal;
import org.hibernate.audit.ModificationType;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.Column;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.CollectionTable;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;

import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.greaterThan;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;
import static org.hibernate.query.sqm.ComparisonOperator.NOT_DISTINCT_FROM;

/// Row identity and revision predicates shared by collection mutations and bulk deletion.
@Internal
abstract class CollectionAuditRows {
	final AuditStatements changeset;
	final BulkStatement statement;
	final CollectionTable collection;

	CollectionAuditRows(@Nonnull AuditStatements changeset, @Nonnull CollectionTable collection) {
		this.changeset = changeset;
		this.statement = changeset.statement;
		this.collection = collection;
	}

	@Nonnull
	final Predicate notDeleted(@Nonnull NamedTableReference row) {
		final var type = collection.modificationTypeMapping();
		return notEqual( column( row, type ), statement.parameter( ModificationType.DEL, type.getJdbcMapping() ) );
	}

	@Nonnull
	final Predicate notCurrent(@Nonnull NamedTableReference row) {
		final var revision = collection.changesetIdMapping();
		return notEqual( column( row, revision ), changeset.value( revision ) );
	}

	@Nonnull
	final Predicate latest(@Nonnull NamedTableReference row) {
		final var revision = collection.changesetIdMapping();
		final var later = table( collection.auditTableName(), "n" );
		return not( statement.exists(
				statement.from( later ),
				and(
						match( later, row, collection.identityColumns() ),
						greaterThan( column( later, revision ), column( row, revision ) )
				)
		) );
	}

	@Nonnull
	static Predicate match(
			@Nonnull NamedTableReference left,
			@Nonnull NamedTableReference right,
			@Nonnull List<Column> columns
	) {
		final var restrictions = new Predicate[columns.size()];
		for ( int i = 0; i < columns.size(); i++ ) {
			final var column = columns.get( i );
			restrictions[i] = new ComparisonPredicate(
					column.reference( left ),
					column.nullable() ? NOT_DISTINCT_FROM : EQUAL,
					column.reference( right )
			);
		}
		return and( restrictions );
	}
}

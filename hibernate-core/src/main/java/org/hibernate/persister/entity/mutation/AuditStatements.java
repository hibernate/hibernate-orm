package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.audit.ModificationType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AuditMapping;
import org.hibernate.metamodel.mapping.DiscriminatorValue;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.Column;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.or;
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

	/// Restricts the rows of a table shared by the hierarchy to entities of the
	/// given subclass.
	@Nonnull
	static Predicate discriminatorRestriction(@Nonnull EntityPersister persister, @Nonnull NamedTableReference table) {
		final var discriminatorMapping = castNonNull( persister.getDiscriminatorMapping() );
		final var type = (BasicType<?>) discriminatorMapping.getJdbcMapping();
		final var column = new ColumnReference( table, discriminatorMapping );
		final List<DiscriminatorValue> values = discriminatorValues( persister );
		final boolean includeNull = values.contains( DiscriminatorValue.Special.NULL );
		// "not null" includes every non-null value except the literals of other types
		final boolean negated = values.contains( DiscriminatorValue.Special.NOT_NULL );
		final var literals = new InListPredicate( column, negated, null );
		for ( var value : negated ? discriminatorValues( persister.getRootEntityDescriptor() ) : values ) {
			if ( value instanceof DiscriminatorValue.Literal literal && ( !negated || !values.contains( value ) ) ) {
				literals.addExpression( new QueryLiteral<>( literal.value(), type ) );
			}
		}
		final List<Predicate> restrictions = new ArrayList<>();
		if ( negated ) {
			restrictions.add( not( isNull( column ) ) );
		}
		if ( !literals.getListExpressions().isEmpty() ) {
			restrictions.add( literals );
		}
		if ( restrictions.isEmpty() ) {
			assert includeNull;
			return isNull( column );
		}
		final var restriction =
				restrictions.size() == 1 ? restrictions.get( 0 ) : and( restrictions.toArray( new Predicate[0] ) );
		return includeNull ? or( isNull( column ), restriction ) : restriction;
	}

	/// The discriminator values of the given type and its subtypes.
	@Nonnull
	private static List<DiscriminatorValue> discriminatorValues(@Nonnull EntityMappingType type) {
		final List<DiscriminatorValue> values = new ArrayList<>();
		values.add( type.getDiscriminatorValue() );
		for ( var subtype : type.getSubMappingTypes() ) {
			values.add( subtype.getDiscriminatorValue() );
		}
		return values;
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

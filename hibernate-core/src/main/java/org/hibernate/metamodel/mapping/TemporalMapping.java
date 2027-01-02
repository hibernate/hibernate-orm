package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.mapping.Property;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.exec.internal.TemporalJdbcParameter;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;

/**
 * Metadata about temporal columns for entities enabled for temporal history.
 *
 * @see org.hibernate.annotations.Temporal
 *
 * @author Gavin King
 *
 * @since 7.4
 */
@Incubating(since = "5.4")
public interface TemporalMapping extends AuxiliaryMapping {

	@Override
	default boolean hasHistory() {
		return true;
	}

	@Override
	@Nullable
	default Expression createAsOfExpression(
			@Nonnull String tableExpression,
			@Nonnull LoadQueryInfluencers influencers
	) {
		if ( !getTableName().equals( tableExpression ) ) {
			return null;
		}
		final var factory = influencers.getSessionFactory();
		final var changesets = factory.getChangesetCoordinator();
		final var dialect = factory.getJdbcServices().getDialect();
		final var support = dialect.getTemporalTableSupport();
		final var options = factory.getSessionFactoryOptions();
		final var strategy = options.getTemporalTableStrategy();
		// A temporal entity in an all-revisions query is read as its current state.
		final boolean current = influencers.getTemporalIdentifier() == null || influencers.isAllRevisions();
		if ( !changesets.isIdentifierTypeInstant() || !support.useAsOfOperator( strategy )
				|| current && !support.useAsOfOperatorForCurrent( strategy ) ) {
			return null;
		}
		if ( current && changesets.useServerTimestamp( dialect ) ) {
			final var jdbcMapping = getJdbcMapping();
			final var timestamp = TemporalPreservationGuard.currentInstantExpression(
					dialect,
					jdbcMapping,
					options.isTemporalPreservationEnabled(),
					tableExpression
			);
			return new SelfRenderingSqlFragmentExpression( timestamp, jdbcMapping );
		}
		return new TemporalJdbcParameter( getEndingColumnMapping(), current );
	}

	@Override
	@Nullable
	default SelectableMapping getVersionStart(@Nonnull String originalTableName, @Nonnull LoadQueryInfluencers influencers) {
		return readsHistoryAtOwnerRevision( influencers ) ? getStartingColumnMapping() : null;
	}

	@Override
	@Nullable
	default TemporalMapping forInverseCollection(@Nonnull Property inverseProperty) {
		return inverseProperty.isTemporalExcluded() ? null : this;
	}

	@Nonnull
	SelectableMapping getStartingColumnMapping();

	@Nonnull
	SelectableMapping getEndingColumnMapping();

	@Nonnull
	ColumnValueBinding createStartingValueBinding(@Nonnull ColumnReference startingColumnReference);

	@Nonnull
	ColumnValueBinding createEndingValueBinding(@Nonnull ColumnReference endingColumnReference);

	@Nonnull
	ColumnValueBinding createNullEndingValueBinding(@Nonnull ColumnReference endingColumnReference);
}

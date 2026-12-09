package org.hibernate.query.sqm.tree.spi.domain;

import jakarta.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.hibernate.Internal;
import org.hibernate.metamodel.model.domain.BagPersistentAttribute;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.metamodel.model.domain.ListPersistentAttribute;
import org.hibernate.metamodel.model.domain.ManagedDomainType;
import org.hibernate.metamodel.model.domain.MapPersistentAttribute;
import org.hibernate.metamodel.model.domain.SetPersistentAttribute;
import org.hibernate.query.SemanticException;
import org.hibernate.query.criteria.JpaCrossJoin;
import org.hibernate.query.criteria.JpaCteCriteria;
import org.hibernate.query.criteria.JpaDerivedJoin;
import org.hibernate.query.criteria.JpaEntityJoin;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.criteria.JpaFunctionJoin;
import org.hibernate.query.criteria.JpaJoin;
import org.hibernate.query.criteria.JpaPath;
import org.hibernate.query.criteria.JpaSelection;
import org.hibernate.query.criteria.JpaSetReturningFunction;
import org.hibernate.query.hql.spi.SqmCreationState;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SqmPathSource;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmJoinType;
import org.hibernate.query.sqm.tree.spi.SqmRenderContext;
import org.hibernate.query.sqm.tree.spi.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmSetReturningFunction;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCrossJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmCteJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmDerivedJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmEntityJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmFunctionJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmRoot;
import org.hibernate.query.sqm.tree.spi.select.SqmSubQuery;
import org.hibernate.spi.NavigablePath;

import jakarta.annotation.Nonnull;
import jakarta.persistence.criteria.Fetch;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Subquery;
import jakarta.persistence.metamodel.CollectionAttribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ListAttribute;
import jakarta.persistence.metamodel.MapAttribute;
import jakarta.persistence.metamodel.PluralAttribute;
import jakarta.persistence.metamodel.SetAttribute;
import jakarta.persistence.metamodel.SingularAttribute;

import static java.util.Collections.emptyList;
import static java.util.Collections.unmodifiableList;
import static org.hibernate.query.sqm.internal.SqmUtil.findCompatibleFetchJoin;
import static org.hibernate.query.sqm.spi.SqmCreationHelper.buildRootNavigablePath;

/**
 * Convenience base class for SqmFrom implementations
 *
 * @author Steve Ebersole
 */
public abstract class AbstractSqmFrom<O,T> extends AbstractSqmPath<T> implements SqmFrom<O,T> {
	private @Nullable String alias;

	private @Nullable List<SqmJoin<T, ?>> joins;
	private @Nullable List<SqmTreatedFrom<O,T,?>> treats;

	protected AbstractSqmFrom(
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqmPathSource<T> referencedNavigable,
			@Nonnull SqmFrom<?, ?> lhs,
			@Nullable String alias,
			@Nonnull NodeBuilder nodeBuilder) {
		super( navigablePath, referencedNavigable, lhs, nodeBuilder );
		if ( lhs == null ) {
			throw new IllegalArgumentException( "LHS cannot be null" );
		}
		this.alias = alias;
	}

	/**
	 * Intended for use with {@link SqmRoot}
	 */
	protected AbstractSqmFrom(
			@Nonnull EntityDomainType<T> entityType,
			@Nullable String alias,
			@Nonnull NodeBuilder nodeBuilder) {
		super(
				buildRootNavigablePath( entityType.getHibernateEntityName(), alias ),
				(SqmEntityDomainType<T>) entityType,
				null,
				nodeBuilder
		);

		this.alias = alias;
	}

	/**
	 * Intended for use with {@link SqmTreatedRoot} to {@link SqmRoot}
	 */
	protected AbstractSqmFrom(
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqmPathSource<T> entityType,
			@Nullable String alias,
			@Nonnull NodeBuilder nodeBuilder) {
		super( navigablePath, entityType, null, nodeBuilder );
		this.alias = alias;
	}

	/**
	 * Intended for use with {@link SqmCorrelatedRootJoin} through {@link SqmRoot}
	 */
	protected AbstractSqmFrom(
			@Nonnull NavigablePath navigablePath,
			@Nonnull SqmPathSource<T> referencedNavigable,
			@Nonnull NodeBuilder nodeBuilder) {
		super( navigablePath, referencedNavigable, null, nodeBuilder );
	}

	protected void copyTo(@Nonnull AbstractSqmFrom<O, T> target, @Nonnull SqmCopyContext context) {
		super.copyTo( target, context );
		final var joins = this.joins;
		if ( joins != null ) {
			target.joins = copyJoins( context, joins );
		}
		final var treats = this.treats;
		if ( treats != null ) {
			target.treats = copyTreats( context, treats );
		}
	}

	@Nonnull
	private ArrayList<SqmTreatedFrom<O, T, ?>> copyTreats(
			@Nonnull SqmCopyContext context, @Nonnull List<SqmTreatedFrom<O, T, ?>> treats) {
		final ArrayList<SqmTreatedFrom<O, T, ?>> newTreats =
				new ArrayList<>( treats.size() );
		for ( var treat : treats ) {
			newTreats.add( treat.copy( context ) );
		}
		return newTreats;
	}

	@Nonnull
	private static <T> ArrayList<SqmJoin<T, ?>> copyJoins(
			@Nonnull SqmCopyContext context, @Nonnull List<SqmJoin<T, ?>> joins) {
		final ArrayList<SqmJoin<T, ?>> newJoins =
				new ArrayList<>( joins.size() );
		for ( var join : joins ) {
			newJoins.add( join.copy( context ) );
		}
		return newJoins;
	}

	@Override
	public @Nullable String getExplicitAlias() {
		return alias;
	}

	@Override
	public void setExplicitAlias(@Nullable String explicitAlias) {
		this.alias = explicitAlias;
	}

	@Nonnull
	@Override
	public SqmPath<?> resolvePathPart(
			@Nonnull String name,
			boolean isTerminal,
			@Nonnull SqmCreationState creationState) {
		// Try to resolve an existing attribute join without ON clause
		SqmPath<?> resolvedPath = null;
		for ( var sqmJoin : getSqmJoins() ) {
			// We can only match singular joins here, as plural path parts are interpreted like sub-queries
			if ( sqmJoin instanceof SqmSingularJoin<?, ?> attributeJoin
					&& name.equals( sqmJoin.getReferencedPathSource().getPathName() ) ) {
				if ( attributeJoin.getJoinPredicate() == null ) {
					// todo (6.0): to match the expectation of the JPA spec I think we also have to check
					//  that the join type is INNER or the default join type for the attribute,
					//  but as far as I understand, in 5.x we expect to ignore this behavior
//							if ( attributeJoin.getSqmJoinType() != SqmJoinType.INNER ) {
//								if ( attributeJoin.getAttribute().isCollection() ) {
//									continue;
//								}
//								if ( modelPartContainer == null ) {
//									modelPartContainer = findModelPartContainer( attributeJoin, creationState );
//								}
//								final TableGroupJoinProducer joinProducer = (TableGroupJoinProducer) modelPartContainer.findSubPart(
//										name,
//										null
//								);
//								if ( attributeJoin.getSqmJoinType().getCorrespondingSqlJoinType() != joinProducer.getDefaultSqlAstJoinType( null ) ) {
//									continue;
//								}
//							}
					resolvedPath = sqmJoin;
					if ( attributeJoin.isFetched() ) {
						break;
					}
				}
			}
		}
		if ( resolvedPath != null ) {
			return resolvedPath;
		}
		final var sqmPath = get( name, true );
		creationState.getProcessingStateStack().getCurrent().getPathRegistry().register( sqmPath );
		return sqmPath;
	}

	@Override
	@Nonnull
	public List<Join<T, ?>> getJoinList() {
		return joins != null
				? new ArrayList<>( joins )
				: new ArrayList<>(1);
	}

	@Override
	public boolean hasJoins() {
		return joins != null && !joins.isEmpty();
	}

	@Override
	@Nonnull
	public List<SqmJoin<T, ?>> getSqmJoins() {
		return joins == null ? emptyList() : unmodifiableList( joins );
	}

	@Override
	public int getNumberOfJoins() {
		return joins == null ? 0 : joins.size();
	}

	@Override
	public void addSqmJoin(@Nonnull SqmJoin<T, ?> join) {
		if ( joins == null ) {
			joins = new ArrayList<>();
		}
		joins.add( join );
		findRoot().addOrderedJoin( join );
	}

	/**
	 * Remove every left fetch join, at any depth, along with the joins which
	 * belong to it, and turn every other fetch join into a plain join, which
	 * still restricts the results.
	 */
	@Internal
	public void removeLeftFetchJoins() {
		removeFetchJoins( null );
	}

	/**
	 * Remove every left fetch join, at any depth, along with the joins which
	 * belong to it, and every inner fetch join of a collection, after passing
	 * it to the given consumer, which may restrict the results to those which
	 * have an element of the collection instead. Every other fetch join becomes
	 * a plain join, which still restricts the results.
	 */
	@Internal
	public void removeFetchJoins(@Nullable Consumer<SqmAttributeJoin<?, ?>> innerCollectionFetchConsumer) {
		final var joins = this.joins;
		if ( joins != null ) {
			for ( var join : new ArrayList<>( joins ) ) {
				if ( join instanceof SqmAttributeJoin<T, ?> attributeJoin
						&& attributeJoin.isFetched()
						&& ( join.getSqmJoinType() == SqmJoinType.LEFT
							|| innerCollectionFetchConsumer != null && attributeJoin.getAttribute().isCollection() ) ) {
					if ( join.getSqmJoinType() != SqmJoinType.LEFT ) {
						innerCollectionFetchConsumer.accept( attributeJoin );
					}
					joins.remove( join );
					final var orderedJoins = findRoot().getOrderedJoins();
					if ( orderedJoins != null ) {
						removeTransitively( orderedJoins, join );
					}
				}
				else {
					if ( join instanceof SqmAttributeJoin<T, ?> attributeJoin ) {
						attributeJoin.clearFetched();
					}
					if ( join instanceof AbstractSqmFrom<?, ?> from ) {
						from.removeFetchJoins( innerCollectionFetchConsumer );
					}
				}
			}
		}
		for ( var treat : getSqmTreats() ) {
			if ( treat instanceof AbstractSqmFrom<?, ?> from ) {
				from.removeFetchJoins( innerCollectionFetchConsumer );
			}
		}
	}

	private static void removeTransitively(@Nonnull List<SqmJoin<?, ?>> orderedJoins, @Nonnull SqmJoin<?, ?> join) {
		orderedJoins.remove( join );
		join.visitSqmJoins( nested -> removeTransitively( orderedJoins, nested ) );
	}

	@Override
	public void visitSqmJoins(@Nonnull Consumer<SqmJoin<T, ?>> consumer) {
		if ( joins != null ) {
			joins.forEach( consumer );
		}
	}

	@Override
	@Nonnull
	public List<SqmTreatedFrom<O, T, ?>> getSqmTreats() {
		return treats == null ? emptyList() : treats;
	}

	protected <S extends T> @Nullable SqmTreatedFrom<O,T,S> findTreat(
			@Nonnull ManagedDomainType<S> targetType, @Nullable String alias) {
		if ( treats != null ) {
			for ( var treat : treats ) {
				if ( treat.getTreatTarget() == targetType
						&& Objects.equals( treat.getExplicitAlias(), alias ) ) {
					@SuppressWarnings("unchecked") // Safe, we checked target type
					final var castTreat = (SqmTreatedFrom<O, T, S>) treat;
					return castTreat;
				}
			}
		}
		return null;
	}

	@Nonnull
	protected <S extends T, X extends SqmTreatedFrom<O,T,S>> X addTreat(@Nonnull X treat) {
		if ( treats == null ) {
			treats = new ArrayList<>();
		}
		treats.add( treat );
		return treat;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// JPA


	@Nullable
	@Override
	public JpaPath<?> getParentPath() {
		return getLhs();
	}

	@Nonnull
	@Override
	public SqmFrom<O,T> getCorrelationParent() {
		throw new IllegalStateException( "Not correlated" );
	}

	@Nonnull
	public abstract SqmCorrelation<O, T> createCorrelation();

	@Override
	public boolean isCorrelated() {
		return false;
	}

	@Nonnull
	@Override
	public Set<Join<T, ?>> getJoins() {
		return getSqmJoins().stream()
				.filter( sqmJoin -> sqmJoin instanceof SqmAttributeJoin<?,?> attributeJoin
						&& !attributeJoin.isFetched() )
				.collect( Collectors.toSet() );
	}

	@Override
	public boolean hasImplicitlySelectableJoin() {
		return getSqmJoins().stream()
				.anyMatch( sqmJoin -> sqmJoin instanceof SqmAttributeJoin<?,?> attributeJoin
						&& attributeJoin.isImplicitlySelectable() );
	}

	@Nonnull
	@Override
	public <A> SqmSingularJoin<T, A> join(@Nonnull SingularAttribute<? super T, A> attribute) {
		return join( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <A> SqmSingularJoin<T, A> join(@Nonnull SingularAttribute<? super T, A> attribute, @Nonnull JoinType jt) {
		final var join =
				buildSingularJoin( (SqmSingularPersistentAttribute<? super T, A>) attribute,
						SqmJoinType.from( jt ), false );
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	public <X> SqmEntityJoin<T, X> join(@Nonnull Class<X> targetEntityClass, @Nonnull SqmJoinType joinType) {
		return join( nodeBuilder().getJpaMetamodel().entity( targetEntityClass ), joinType );
	}

	@Nonnull
	@Override
	public <X> SqmEntityJoin<T, X> join(@Nonnull EntityDomainType<X> targetEntityDescriptor) {
		return join( targetEntityDescriptor, SqmJoinType.INNER );
	}

	@Nonnull
	private <X> SqmEntityJoin<T, X> join(@Nonnull EntityDomainType<X> targetEntityDescriptor, @Nonnull SqmJoinType joinType) {
		//noinspection unchecked
		final var root = (SqmRoot<T>) findRoot();
		final var sqmEntityJoin = new SqmEntityJoin<>(
				targetEntityDescriptor,
				generateAlias(),
				joinType,
				root
		);
		root.addSqmJoin( sqmEntityJoin );
		return sqmEntityJoin;
	}

	@Nonnull
	@Override
	public <A> SqmBagJoin<T, A> join(@Nonnull CollectionAttribute<? super T, A> attribute) {
		return join( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <E> SqmBagJoin<T, E> join(@Nonnull CollectionAttribute<? super T, E> attribute, @Nonnull JoinType jt) {
		final var join = buildBagJoin(
				(BagPersistentAttribute<? super T, E>) attribute,
				SqmJoinType.from( jt ),
				false
		);
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <E> SqmSetJoin<T, E> join(@Nonnull SetAttribute<? super T, E> attribute) {
		return join( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <E> SqmSetJoin<T, E> join(@Nonnull SetAttribute<? super T, E> attribute, @Nonnull JoinType jt) {
		final var join = buildSetJoin(
				(SetPersistentAttribute<? super T, E>) attribute,
				SqmJoinType.from( jt ),
				false
		);
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <E> SqmListJoin<T, E> join(@Nonnull ListAttribute<? super T, E> attribute) {
		return join( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <E> SqmListJoin<T, E> join(@Nonnull ListAttribute<? super T, E> attribute, @Nonnull JoinType jt) {
		final var join = buildListJoin(
				(ListPersistentAttribute<? super T, E>) attribute,
				SqmJoinType.from( jt ),
				false
		);
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <K, V> SqmMapJoin<T, K, V> join(@Nonnull MapAttribute<? super T, K, V> attribute) {
		return join( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <K, V> SqmMapJoin<T, K, V> join(@Nonnull MapAttribute<? super T, K, V> attribute, @Nonnull JoinType jt) {
		final var join = buildMapJoin(
				(MapPersistentAttribute<? super T, K, V>) attribute,
				SqmJoinType.from( jt ),
				false
		);
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <Y> SqmAttributeJoin<T, Y> join(@Nonnull String attributeName) {
		return join( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <Y> SqmAttributeJoin<T, Y> join(@Nonnull String attributeName, @Nonnull JoinType jt) {
		final var subPathSource = (SqmPathSource<Y>)
				getReferencedPathSource().getSubPathSource( attributeName );
		return buildJoin( subPathSource, SqmJoinType.from( jt ), false );
	}

	@Nonnull
	@Override
	public <X> JpaEntityJoin<T, X> join(@Nonnull Class<X> entityJavaType, @Nonnull org.hibernate.query.common.JoinType joinType) {
		return join( entityJavaType, SqmJoinType.from( joinType ) );
	}

	@Nonnull
	@Override
	public <X> JpaEntityJoin<T, X> join(@Nonnull EntityDomainType<X> entity, @Nonnull org.hibernate.query.common.JoinType joinType) {
		return join( entity, SqmJoinType.from( joinType ) );
	}

	@Nonnull
	@Override
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery, @Nonnull org.hibernate.query.common.JoinType joinType) {
		return join( subquery, SqmJoinType.from( joinType ) );
	}

	@Nonnull
	@Override
	public <X> JpaDerivedJoin<X> joinLateral(@Nonnull Subquery<X> subquery, @Nonnull org.hibernate.query.common.JoinType joinType) {
		return joinLateral( subquery, SqmJoinType.from( joinType) );
	}

	@Nonnull
	@Override
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery, @Nonnull org.hibernate.query.common.JoinType joinType, boolean lateral) {
		return join( subquery, SqmJoinType.from( joinType ), lateral );
	}

	@Nonnull
	@Override
	public <X> JpaJoin<?, X> join(@Nonnull JpaCteCriteria<X> cte, @Nonnull org.hibernate.query.common.JoinType joinType) {
		return join( cte, SqmJoinType.from( joinType ) );
	}

	@Nonnull
	@Override
	public <Y> SqmBagJoin<T, Y> joinCollection(@Nonnull String attributeName) {
		return joinCollection( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <Y> SqmBagJoin<T, Y> joinCollection(@Nonnull String attributeName, @Nonnull JoinType jt) {
		final var joinedPathSource = getReferencedPathSource().getSubPathSource( attributeName );
		if ( joinedPathSource instanceof BagPersistentAttribute ) {
			final var join = buildBagJoin(
					(BagPersistentAttribute<T, Y>) joinedPathSource,
					SqmJoinType.from( jt ),
					false
			);
			addSqmJoin( join );
			return join;
		}

		throw new IllegalArgumentException(
				String.format(
						Locale.ROOT,
						"Passed attribute name [%s] did not correspond to a collection (bag) reference [%s] relative to %s",
						attributeName,
						joinedPathSource,
						getNavigablePath()
				)
		);
	}

	@Nonnull
	@Override
	public <Y> SqmSetJoin<T, Y> joinSet(@Nonnull String attributeName) {
		return joinSet( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <Y> SqmSetJoin<T, Y> joinSet(@Nonnull String attributeName, @Nonnull JoinType jt) {
		final var joinedPathSource = getReferencedPathSource().getSubPathSource( attributeName );
		if ( joinedPathSource instanceof SetPersistentAttribute ) {
			final var join = buildSetJoin(
					(SetPersistentAttribute<T, Y>) joinedPathSource,
					SqmJoinType.from( jt ),
					false
			);
			addSqmJoin( join );
			return join;
		}

		throw new IllegalArgumentException(
				String.format(
						Locale.ROOT,
						"Passed attribute name [%s] did not correspond to a collection (set) reference [%s] relative to %s",
						attributeName,
						joinedPathSource,
						getNavigablePath()
				)
		);
	}

	@Nonnull
	@Override
	public <Y> SqmListJoin<T, Y> joinList(@Nonnull String attributeName) {
		return joinList( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <Y> SqmListJoin<T, Y> joinList(@Nonnull String attributeName, @Nonnull JoinType jt) {
		final var joinedPathSource = getReferencedPathSource().getSubPathSource( attributeName );

		if ( joinedPathSource instanceof ListPersistentAttribute ) {
			final var join = buildListJoin(
					(ListPersistentAttribute<T, Y>) joinedPathSource,
					SqmJoinType.from( jt ),
					false
			);
			addSqmJoin( join );
			return join;
		}

		throw new IllegalArgumentException(
				String.format(
						Locale.ROOT,
						"Passed attribute name [%s] did not correspond to a collection (list) reference [%s] relative to %s",
						attributeName,
						joinedPathSource,
						getNavigablePath()
				)
		);
	}

	@Nonnull
	@Override
	public <K, V> SqmMapJoin<T, K, V> joinMap(@Nonnull String attributeName) {
		return joinMap( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <K, V> SqmMapJoin<T, K, V> joinMap(@Nonnull String attributeName, @Nonnull JoinType jt) {
		final var joinedPathSource = getReferencedPathSource().getSubPathSource( attributeName );

		if ( joinedPathSource instanceof MapPersistentAttribute<?, ?, ?> ) {
			final var join = buildMapJoin(
					(MapPersistentAttribute<T, K, V>) joinedPathSource,
					SqmJoinType.from( jt ),
					false
			);
			addSqmJoin( join );
			return join;
		}

		throw new IllegalArgumentException(
				String.format(
						Locale.ROOT,
						"Passed attribute name [%s] did not correspond to a collection (map) reference [%s] relative to %s",
						attributeName,
						joinedPathSource,
						getNavigablePath()
				)
		);
	}

	@Nonnull
	@Override
	public <R> SqmEntityJoin<T, R> join(@Nonnull Class<R> entityJavaType) {
		return join( nodeBuilder().getDomainModel().entity( entityJavaType ) );
	}

	@Nonnull
	@Override
	public <R> SqmEntityJoin<T, R> join(@Nonnull EntityType<R> entityType) {
		return join( entityType, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <Y> SqmEntityJoin<T, Y> join(@Nonnull Class<Y> entityJavaType, @Nonnull JoinType joinType) {
		return join( nodeBuilder().getDomainModel().entity( entityJavaType ), joinType );
	}

	@Nonnull
	@Override
	public <Y> SqmEntityJoin<T, Y> join(@Nonnull EntityType<Y> entity, @Nonnull JoinType joinType) {
		//noinspection unchecked
		final var root = (SqmRoot<T>) findRoot();
		final var join = new SqmEntityJoin<>( entity, generateAlias(), joinType, root );
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery) {
		return join( subquery, SqmJoinType.INNER, false, generateAlias() );
	}

	@Nonnull
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery, @Nonnull SqmJoinType joinType) {
		return join( subquery, joinType, false, generateAlias() );
	}

	@Nonnull
	@Override
	public <X> JpaDerivedJoin<X> joinLateral(@Nonnull Subquery<X> subquery) {
		return join( subquery, SqmJoinType.INNER, true, generateAlias() );
	}

	@Nonnull
	public <X> JpaDerivedJoin<X> joinLateral(@Nonnull Subquery<X> subquery, @Nonnull SqmJoinType joinType) {
		return join( subquery, joinType, true, generateAlias() );
	}

	@Nonnull
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery, @Nonnull SqmJoinType joinType, boolean lateral) {
		return join( subquery, joinType, lateral, generateAlias() );
	}

	@Nonnull
	public <X> JpaDerivedJoin<X> join(@Nonnull Subquery<X> subquery, @Nonnull SqmJoinType joinType, boolean lateral, @Nullable String alias) {
		validateComplianceFromSubQuery();
		//noinspection unchecked
		final var derivedJoin =
				new SqmDerivedJoin<>( (SqmSubQuery<X>) subquery, alias, joinType, lateral, (SqmRoot<X>) findRoot() );
		//noinspection unchecked
		addSqmJoin( (SqmJoin<T, ?>) derivedJoin );
		return derivedJoin;
	}

	@Nonnull
	@Override
	public <X> SqmJoin<?, X> join(@Nonnull JpaCteCriteria<X> cte) {
		return join( cte, SqmJoinType.INNER, generateAlias() );
	}

	@Nonnull
	public <X> SqmJoin<?, X> join(@Nonnull JpaCteCriteria<X> cte, @Nonnull SqmJoinType joinType) {
		return join( cte, joinType, generateAlias() );
	}

	@Nonnull
	public <X> SqmJoin<?, X> join(@Nonnull JpaCteCriteria<X> cte, @Nonnull SqmJoinType joinType, @Nullable String alias) {
		validateComplianceFromSubQuery();
		//noinspection unchecked
		final var cteJoin =
				new SqmCteJoin<>( ( SqmCteStatement<X> ) cte, alias, joinType, (SqmRoot<X>) findRoot() );
		//noinspection unchecked
		addSqmJoin( (SqmJoin<T, ?>) cteJoin );
		return cteJoin;
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinLateral(@Nonnull JpaSetReturningFunction<X> function, @Nonnull SqmJoinType joinType) {
		return join( function, joinType, true );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinLateral(@Nonnull JpaSetReturningFunction<X> function) {
		return join( function, SqmJoinType.INNER, true );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> join(@Nonnull JpaSetReturningFunction<X> function, @Nonnull SqmJoinType joinType) {
		return join( function, joinType, false );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> join(@Nonnull JpaSetReturningFunction<X> function) {
		return join( function, SqmJoinType.INNER, false );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> join(@Nonnull JpaSetReturningFunction<X> function, @Nonnull SqmJoinType joinType, boolean lateral) {
		validateComplianceFromFunction();
		//noinspection unchecked
		final var functionJoin =
				new SqmFunctionJoin<>(
						(SqmSetReturningFunction<X>) function,
						generateAlias(),
						joinType, lateral,
						(SqmRoot<Object>) findRoot()
				);
		//noinspection unchecked
		addSqmJoin( (SqmJoin<T, ?>) functionJoin );
		return functionJoin;
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArray(@Nonnull String arrayAttributeName) {
		return joinArray( arrayAttributeName, SqmJoinType.INNER );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArray(@Nonnull String arrayAttributeName, @Nonnull SqmJoinType joinType) {
		return join( nodeBuilder().unnestArray( get( arrayAttributeName ) ), joinType, true );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArray(@Nonnull SingularAttribute<? super T, X[]> arrayAttribute) {
		return joinArray( arrayAttribute, SqmJoinType.INNER );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArray(@Nonnull SingularAttribute<? super T, X[]> arrayAttribute, @Nonnull SqmJoinType joinType) {
		return join( nodeBuilder().unnestArray( get( arrayAttribute ) ), joinType, true );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArrayCollection(@Nonnull String collectionAttributeName) {
		return joinArrayCollection( collectionAttributeName, SqmJoinType.INNER );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArrayCollection(@Nonnull String collectionAttributeName, @Nonnull SqmJoinType joinType) {
		return join( nodeBuilder().unnestCollection( get( collectionAttributeName ) ), joinType, true );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArrayCollection(@Nonnull SingularAttribute<? super T, ? extends Collection<X>> collectionAttribute) {
		return joinArrayCollection( collectionAttribute, SqmJoinType.INNER );
	}

	@Nonnull
	@Override
	public <X> JpaFunctionJoin<X> joinArrayCollection(
			@Nonnull SingularAttribute<? super T, ? extends Collection<X>> collectionAttribute,
			@Nonnull SqmJoinType joinType) {
		return join( nodeBuilder().unnestCollection( get( collectionAttribute ) ), joinType, true );
	}

	private void validateComplianceFromSubQuery() {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			throw new IllegalStateException(
					"The JPA specification does not support subqueries in the from clause. "
					+ "Please disable the JPA query compliance if you want to use this feature." );
		}
	}

	private void validateComplianceFromFunction() {
		if ( nodeBuilder().isJpaQueryComplianceEnabled() ) {
			throw new IllegalStateException(
					"The JPA specification does not support functions in the from clause. "
					+ "Please disable the JPA query compliance if you want to use this feature." );
		}
	}

	@Nonnull
	@Override
	public <X> JpaCrossJoin<T, X> crossJoin(@Nonnull Class<X> entityJavaType) {
		return crossJoin( nodeBuilder().getDomainModel().entity( entityJavaType ) );
	}

	@Nonnull
	@Override
	public <X> JpaCrossJoin<T, X> crossJoin(@Nonnull EntityDomainType<X> entity) {
		@SuppressWarnings("unchecked")
		final var root = (SqmRoot<T>) findRoot();
		final SqmCrossJoin<T, X> crossJoin =
				new SqmCrossJoin<>( (SqmEntityDomainType<X>) entity, generateAlias(), root );
		addSqmJoin( crossJoin );
		return crossJoin;
	}

	@Nonnull
	@Override
	public Set<Fetch<T, ?>> getFetches() {
		//noinspection unchecked
		return (Set<Fetch<T, ?>>) (Set<?>) getSqmJoins().stream()
				.filter( sqmJoin -> sqmJoin instanceof SqmAttributeJoin<?,?> attributeJoin
						&& attributeJoin.isFetched() )
				.collect( Collectors.toSet() );
	}

	@Nonnull
	@Override
	public <A> SqmSingularJoin<T,A> fetch(@Nonnull SingularAttribute<? super T, A> attribute) {
		return fetch( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <A> SqmSingularJoin<T, A> fetch(@Nonnull SingularAttribute<? super T, A> attribute, @Nonnull JoinType jt) {
		final var persistentAttribute = (SqmSingularPersistentAttribute<? super T, A>) attribute;
		final var compatibleFetchJoin =
				findCompatibleFetchJoin( this, persistentAttribute, SqmJoinType.from( jt ) );
		if ( compatibleFetchJoin != null ) {
			return (SqmSingularJoin<T, A>) compatibleFetchJoin;
		}

		final var join = buildSingularJoin( persistentAttribute, SqmJoinType.from( jt ), true );
		addSqmJoin( join );
		return join;
	}

	@Nonnull
	@Override
	public <A> SqmAttributeJoin<T, A> fetch(@Nonnull PluralAttribute<? super T, ?, A> attribute) {
		return fetch( attribute, JoinType.INNER );
	}

	@Nonnull
	@Override
	public <A> SqmAttributeJoin<T, A> fetch(@Nonnull PluralAttribute<? super T, ?, A> attribute, @Nonnull JoinType jt) {
		return buildJoin(
				(SqmPluralPersistentAttribute<? super T, ?, A>) attribute,
				SqmJoinType.from( jt ),
				true
		);
	}

	@Nonnull
	@Override
	public <A> SqmAttributeJoin<T,A> fetch(@Nonnull String attributeName) {
		return fetch( attributeName, JoinType.INNER );
	}

	@Nonnull
	@Override
	@SuppressWarnings("unchecked")
	public <A> SqmAttributeJoin<T, A> fetch(@Nonnull String attributeName, @Nonnull JoinType jt) {
		return buildJoin(
				(SqmPathSource<A>) getReferencedPathSource().getSubPathSource( attributeName ),
				SqmJoinType.from( jt ),
				true
		);
	}

	@Nonnull
	private <A> SqmAttributeJoin<T, A> buildJoin(
			@Nonnull SqmPathSource<A> joinedPathSource,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		if ( fetched ) {
			final var compatibleFetchJoin =
					findCompatibleFetchJoin( this, joinedPathSource, joinType );
			if ( compatibleFetchJoin != null ) {
				return compatibleFetchJoin;
			}
		}

		final var sqmJoin = buildAttributeJoin( joinedPathSource, joinType, fetched );
		addSqmJoin( sqmJoin );
		return sqmJoin;
	}

	@Nonnull
	private <A> SqmAttributeJoin<T, A> buildAttributeJoin(@Nonnull SqmPathSource<A> joinedPathSource, @Nonnull SqmJoinType joinType, boolean fetched) {
		if ( joinedPathSource instanceof SqmSingularPersistentAttribute<?, A> ) {
			return buildSingularJoin( (SqmSingularPersistentAttribute<T, A>) joinedPathSource, joinType, fetched );
		}
		else if ( joinedPathSource instanceof SqmBagPersistentAttribute<?, A> ) {
			return buildBagJoin( (SqmBagPersistentAttribute<T, A>) joinedPathSource, joinType, fetched );
		}
		else if ( joinedPathSource instanceof SqmListPersistentAttribute<?, A> ) {
			return buildListJoin( (SqmListPersistentAttribute<T, A>) joinedPathSource, joinType, fetched );
		}
		else if ( joinedPathSource instanceof SqmMapPersistentAttribute<?, ?, A> ) {
			return buildMapJoin( (SqmMapPersistentAttribute<T, ?, A>) joinedPathSource, joinType, fetched );
		}
		else if ( joinedPathSource instanceof SqmSetPersistentAttribute<?, A> ) {
			return buildSetJoin( (SqmSetPersistentAttribute<T, A>) joinedPathSource, joinType, fetched );
		}
		else {
			throw new IllegalArgumentException(
					String.format(
							Locale.ROOT,
							"Passed attribute [%s] did not correspond to a joinable reference [%s] relative to %s",
							joinedPathSource.getPathName(),
							joinedPathSource,
							getNavigablePath()
					)
			);
		}
	}

	@Nonnull
	private <A> SqmSingularJoin<T, A> buildSingularJoin(
			@Nonnull SqmSingularPersistentAttribute<? super T, A> attribute,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		if ( attribute.getPathType() instanceof ManagedDomainType ) {
			return new SqmSingularJoin<>(
					this,
					attribute,
					generateAlias(),
					joinType,
					fetched,
					nodeBuilder()
			);
		}

		throw new SemanticException( "Attribute '" + attribute + "' is not joinable", (String) null );
	}

	@Nonnull
	private <E> SqmBagJoin<T, E> buildBagJoin(
			@Nonnull BagPersistentAttribute<? super T, E> attribute,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		return new SqmBagJoin<>(
				this,
				(SqmBagPersistentAttribute<? super T, E>) attribute,
				generateAlias(),
				joinType,
				fetched,
				nodeBuilder()
		);
	}

	@Nonnull
	private <E> SqmListJoin<T, E> buildListJoin(
			@Nonnull ListPersistentAttribute<? super T, E> attribute,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		return new SqmListJoin<>(
				this,
				(SqmListPersistentAttribute<? super T, E>) attribute,
				generateAlias(),
				joinType,
				fetched,
				nodeBuilder()
		);
	}

	@Nonnull
	private <K, V> SqmMapJoin<T, K, V> buildMapJoin(
			@Nonnull MapPersistentAttribute<? super T, K, V> attribute,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		return new SqmMapJoin<>(
				this,
				(SqmMapPersistentAttribute<? super T, K, V>) attribute,
				generateAlias(),
				joinType,
				fetched,
				nodeBuilder()
		);
	}

	@Nonnull
	private <E> SqmSetJoin<T, E> buildSetJoin(
			@Nonnull SetPersistentAttribute<? super T, E> attribute,
			@Nonnull SqmJoinType joinType,
			boolean fetched) {
		return new SqmSetJoin<>(
				this,
				(SqmSetPersistentAttribute<? super T, E>) attribute,
				generateAlias(),
				joinType,
				fetched,
				nodeBuilder()
		);
	}

	@Nonnull
	@Override
	public <S extends T> SqmTreatedFrom<O,T,S> treatAs(@Nonnull Class<S> treatJavaType) {
		return (SqmTreatedFrom<O,T,S>) super.treatAs( treatJavaType );
	}

	@Nonnull
	@Override
	public <S extends T> SqmTreatedFrom<O,T,S> treatAs(@Nonnull EntityDomainType<S> treatTarget) {
		return (SqmTreatedFrom<O,T,S>) super.treatAs( treatTarget );
	}

	@Override
	@Nonnull
	public <S extends T> SqmTreatedFrom<O,T,S> treatAs(@Nonnull Class<S> treatJavaType, @Nullable String alias) {
		return (SqmTreatedFrom<O,T,S>) super.treatAs( treatJavaType, alias );
	}

	@Override
	@Nonnull
	public <S extends T> SqmTreatedFrom<O,T,S> treatAs(@Nonnull EntityDomainType<S> treatTarget, @Nullable String alias) {
		return (SqmTreatedFrom<O,T,S>) super.treatAs( treatTarget, alias );
	}

	@Override
	@Nonnull
	public <S extends T> SqmTreatedFrom<O,T,S> treatAs(@Nonnull Class<S> treatJavaType, @Nullable String alias, boolean fetch) {
		return (SqmTreatedFrom<O,T,S>) super.treatAs( treatJavaType, alias, fetch );
	}

	@Override
	public void appendHqlString(@Nonnull StringBuilder hql, @Nonnull SqmRenderContext context) {
		hql.append( resolveAlias( context ) );
	}

	@Nonnull
	@Override
	public JpaSelection<T> alias(@Nonnull String name) {
		if ( getExplicitAlias() == null ) {
			setExplicitAlias( name );
		}
		return super.alias( name );
	}

	@Nonnull
	@Override
	public JpaExpression<?> id() {
		return nodeBuilder().id( this );
	}

	private int aliasCounter = 0;

	@Nonnull
	private String generateAlias() {
		final String prefix;
		if ( alias == null ) {
			prefix = "var_";
		}
		else if ( alias.startsWith( "var_" ) ) {
			prefix = alias;
		}
		else {
			prefix = "var_" + alias;
		}
		return prefix + "_" + (++aliasCounter);
	}

	// No need for equals/hashCode or isCompatible/cacheHashCode, because the base implementation using NavigablePath
	// is fine for the purpose of matching nodes "syntactically".
	// Since the navigablePath contains the alias, no need to check this separately here

	@Override
	public boolean deepEquals(@Nonnull SqmFrom<?, ?> object) {
		return equals( object )
			&& SqmFrom.areDeepEqual( getSqmJoins(), object.getSqmJoins() )
			&& SqmFrom.areDeepEqual( getSqmTreats(), object.getSqmTreats() );
	}

	@Override
	public boolean isDeepCompatible(@Nonnull SqmFrom<?, ?> object) {
		return isCompatible( object )
				&& SqmFrom.areDeepCompatible( getSqmJoins(), object.getSqmJoins() )
				&& SqmFrom.areDeepCompatible( getSqmTreats(), object.getSqmTreats() );
	}
}

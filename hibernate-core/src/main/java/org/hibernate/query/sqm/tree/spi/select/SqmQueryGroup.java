package org.hibernate.query.sqm.tree.spi.select;

import jakarta.annotation.Nullable;
import jakarta.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import org.hibernate.AssertionFailure;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.internal.SqmCollectionFetchValidator;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.criteria.JpaOrder;
import org.hibernate.query.criteria.JpaQueryGroup;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SemanticQueryWalker;
import org.hibernate.query.sqm.tree.spi.SqmCacheable;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmRenderContext;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.from.SqmJoin;
import org.hibernate.type.descriptor.java.JavaType;

import static java.util.Collections.unmodifiableList;
import static org.hibernate.internal.util.collections.CollectionHelper.listOf;

/**
 * A grouped list of queries connected through a certain set operator.
 *
 * @author Christian Beikov
 */
public class SqmQueryGroup<T> extends SqmQueryPart<T> implements JpaQueryGroup<T> {

	private final List<SqmQueryPart<T>> queryParts;
	private final SetOperator setOperator;

	public SqmQueryGroup(@Nonnull SqmQueryPart<T> queryPart, @Nonnull SetOperator setOperator) {
		this( queryPart.nodeBuilder(), setOperator, listOf( queryPart ) );
	}

	public SqmQueryGroup(
			@Nonnull NodeBuilder nodeBuilder,
			@Nonnull SetOperator setOperator,
			@Nonnull List<SqmQueryPart<T>> queryParts) {
		super( nodeBuilder );
		this.setOperator = setOperator;
		this.queryParts = queryParts;
	}

	@Nonnull
	@Override
	public SqmQueryPart<T> copy(@Nonnull SqmCopyContext context) {
		final var existing = context.getCopy( this );
		if ( existing != null ) {
			return existing;
		}
		else {
			final List<SqmQueryPart<T>> queryParts = new ArrayList<>( this.queryParts.size() );
			for ( SqmQueryPart<T> queryPart : this.queryParts ) {
				queryParts.add( queryPart.copy( context ) );
			}
			final SqmQueryGroup<T> queryGroup =
					context.registerCopy( this,
							new SqmQueryGroup<>( nodeBuilder(), setOperator, queryParts ) );
			copyTo( queryGroup, context );
			return queryGroup;
		}
	}

	@Nonnull
	public List<SqmQueryPart<T>> queryParts() {
		return queryParts;
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> getFirstQuerySpec() {
		return queryParts.get( 0 ).getFirstQuerySpec();
	}

	@Nonnull
	@Override
	public SqmQuerySpec<T> getLastQuerySpec() {
		return queryParts.get( queryParts.size() - 1 ).getLastQuerySpec();
	}

	@Override
	public boolean isSimpleQueryPart() {
		return false;
	}

	@Nullable
	@Override
	public <X> X accept(@Nonnull SemanticQueryWalker<X> walker) {
		return walker.visitQueryGroup( this );
	}

	@Nonnull
	@Override
	public List<SqmQueryPart<T>> getQueryParts() {
		return unmodifiableList( queryParts );
	}

	@Nonnull
	public SetOperator getSetOperator() {
		return setOperator;
	}

	@Nonnull
	@Override
	public SqmQueryGroup<T> setSortSpecifications(@Nonnull List<? extends JpaOrder> sortSpecifications) {
		super.setSortSpecifications( sortSpecifications );
		return this;
	}

	@Nonnull
	@Override
	public SqmQueryGroup<T> setOffset(@Nullable JpaExpression<? extends Number> offset) {
		super.setOffset( offset );
		return this;
	}

	@Nonnull
	@Override
	public SqmQueryGroup<T> setFetch(@Nullable JpaExpression<? extends Number> fetch) {
		super.setFetch( fetch );
		return this;
	}

	@Nonnull
	@Override
	public SqmQueryGroup<T> setFetch(@Nullable JpaExpression<? extends Number> fetch, @Nonnull FetchClauseType fetchClauseType) {
		super.setFetch( fetch, fetchClauseType );
		return this;
	}

	/**
	 * A set operation which removes duplicate rows returns each instance of the
	 * root in one row, apart from the rows which repeat it for an element of a
	 * fetched collection, when every operand selects just its root, and the same
	 * entity in every operand, since the operands always have the same fetches.
	 * That holds whatever the operators of any nested set operations. On the other
	 * hand, a set operation which retains duplicate rows may return an instance in
	 * more than one of its results.
	 */
	@Override
	public boolean producesOneResultPerRoot() {
		return !retainsDuplicates( setOperator )
			&& selectsSameRootAs( getFirstQuerySpec() );
	}

	/**
	 * When every operand selects just its root, and the same entity in every
	 * operand, and either the set operation removes duplicate rows, or every
	 * operand returns each instance of its root in one row, the rows of an
	 * operand which repeat an instance of the root are the rows which a fetched
	 * collection adds, and so they are merged into one result. A set operation
	 * which retains duplicates might also return such an instance from several
	 * operands, and those results are merged too, since nothing identifies the
	 * operand a row belongs to.
	 */
	@Override
	public boolean mergesRepeatedEntities() {
		return selectsSameRootAs( getFirstQuerySpec() )
			&& ( !retainsDuplicates( setOperator ) || everyOperandProducesOneResultPerRoot() );
	}

	private boolean everyOperandProducesOneResultPerRoot() {
		for ( var queryPart : queryParts ) {
			if ( queryPart instanceof SqmQueryGroup<?> queryGroup
					? !queryGroup.mergesRepeatedEntities()
					: !queryPart.producesOneResultPerRoot() ) {
				return false;
			}
		}
		return true;
	}

	private boolean selectsSameRootAs(@Nonnull SqmQuerySpec<?> firstQuerySpec) {
		for ( var queryPart : queryParts ) {
			if ( queryPart instanceof SqmQueryGroup<?> queryGroup ) {
				if ( !queryGroup.selectsSameRootAs( firstQuerySpec ) ) {
					return false;
				}
			}
			else if ( !queryPart.getFirstQuerySpec().selectsSameRootAs( firstQuerySpec ) ) {
				return false;
			}
		}
		return true;
	}

	private static boolean retainsDuplicates(@Nonnull SetOperator setOperator) {
		return switch ( setOperator ) {
			case UNION, INTERSECT, EXCEPT -> false;
			case UNION_ALL, INTERSECT_ALL, EXCEPT_ALL -> true;
		};
	}

	@Override
	public void validateQueryStructureAndFetchOwners() {
		final SqmQuerySpec<T> firstQuerySpec = getFirstQuerySpec();
		// We only need to validate the first query spec regarding fetch owner,
		// because the fetch structure must match in all query parts of the group which we validate next
		firstQuerySpec.validateFetchOwners();
		final List<SqmSelection<?>> firstSelections = firstQuerySpec.getSelectClause().getSelections();
		final int firstSelectionSize = firstSelections.size();
		final List<SqmTypedNode<?>> typedNodes = new ArrayList<>( firstSelectionSize );
		for ( int i = 0; i < firstSelectionSize; i++ ) {
			typedNodes.add( firstSelections.get( i ).getSelectableNode() );
		}
		validateQueryGroupFetchStructure( typedNodes );
	}

	private void validateQueryGroupFetchStructure(@Nonnull List<? extends SqmTypedNode<?>> typedNodes) {
		final int firstSelectionSize = typedNodes.size();
		for ( int i = 0; i < queryParts.size(); i++ ) {
			final SqmQueryPart<T> queryPart = queryParts.get( i );
			if ( queryPart instanceof SqmQueryGroup<?> queryGroup ) {
				queryGroup.validateQueryGroupFetchStructure( typedNodes );
			}
			else if ( queryPart instanceof SqmQuerySpec<?> querySpec ) {
				SqmCollectionFetchValidator.validate( querySpec );
				final var selections = querySpec.getSelectClause().getSelections();
				if ( firstSelectionSize != selections.size() ) {
					throw new SemanticException( "All query parts in a query group must have the same arity", (String) null );
				}
				for ( int j = 0; j < firstSelectionSize; j++ ) {
					final SqmTypedNode<?> firstSqmSelection = typedNodes.get( j );
					final JavaType<?> firstJavaType = firstSqmSelection.getNodeJavaType();
					final JavaType<?> nodeJavaType = selections.get( j ).getNodeJavaType();
					if ( nodeJavaType != null && firstJavaType != null && firstJavaType != nodeJavaType ) {
						throw new SemanticException(
								"Select items of the same index must have the same java type across all query parts", (String) null
						);
					}
					if ( firstSqmSelection instanceof SqmFrom<?, ?> firstFrom ) {
						final var from = (SqmFrom<?, ?>) selections.get( j ).getSelectableNode();
						validateFetchesMatch( firstFrom, from );
					}
				}
			}
			else {
				throw new AssertionFailure( "Unrecognized SqmQueryPart subtype" );
			}
		}
	}

	private void validateFetchesMatch(@Nonnull SqmFrom<?, ?> firstFrom, @Nonnull SqmFrom<?, ?> from) {
		final var firstJoinIter = firstFrom.getSqmJoins().iterator();
		final var joinIter = from.getSqmJoins().iterator();
		while ( firstJoinIter.hasNext() ) {
			final SqmJoin<?, ?> firstSqmJoin = firstJoinIter.next();
			if ( firstSqmJoin instanceof SqmAttributeJoin<?, ?> firstAttrJoin ) {
				if ( firstAttrJoin.isFetched() ) {
					final var matchingAttrJoin = findFirstFetchJoin( joinIter );
					if ( matchingAttrJoin == null || firstAttrJoin.getModel() != matchingAttrJoin.getModel() ) {
						throw new SemanticException(
								"All query parts in a query group must have the same join fetches in the same order", (String) null
						);
					}
					validateFetchesMatch( firstAttrJoin, matchingAttrJoin );
				}
			}
		}
		// At this point, the other iterator should only contain non-fetch joins
		while ( joinIter.hasNext() ) {
			if ( joinIter.next() instanceof SqmAttributeJoin<?, ?> attrJoin
					&& attrJoin.isFetched() ) {
				throw new SemanticException(
						"All query parts in a query group must have the same join fetches in the same order", (String) null
				);
			}
		}
	}

	private static @Nullable SqmAttributeJoin<?, ?> findFirstFetchJoin(@Nonnull Iterator<? extends SqmJoin<?, ?>> joinIter) {
		while ( joinIter.hasNext() ) {
			if ( joinIter.next() instanceof SqmAttributeJoin<?, ?> attrJoin
					&& attrJoin.isFetched() ) {
				return attrJoin;
			}
		}
		return null;
	}

	@Override
	public void appendHqlString(@Nonnull StringBuilder hql, @Nonnull SqmRenderContext context) {
		appendQueryPart( queryParts.get( 0 ), hql, context );
		for ( int i = 1; i < queryParts.size(); i++ ) {
			hql.append( ' ' );
			hql.append( setOperator.sqlString() );
			hql.append( ' ' );
			appendQueryPart( queryParts.get( i ), hql, context );
		}
		super.appendHqlString( hql, context );
	}

	private static void appendQueryPart(@Nonnull SqmQueryPart<?> queryPart, @Nonnull StringBuilder sb, @Nonnull SqmRenderContext context) {
		final boolean needsParenthesis = !queryPart.isSimpleQueryPart()
				|| !queryPart.getSortSpecifications().isEmpty()
				|| queryPart.getOffsetExpression() != null
				|| queryPart.getFetchExpression() != null;
		if ( needsParenthesis ) {
			sb.append( '(' );
		}
		queryPart.appendHqlString( sb, context );
		if ( needsParenthesis ) {
			sb.append( ')' );
		}
	}

	@Override
	public boolean equals(@Nullable Object object) {
		return object instanceof SqmQueryGroup<?> that
			&& super.equals( that )
			&& this.setOperator == that.setOperator
			&& Objects.equals( this.queryParts, that.queryParts );
	}

	@Override
	public int hashCode() {
		int result = super.hashCode();
		result = 31 * result + Objects.hashCode( queryParts );
		result = 31 * result + setOperator.hashCode();
		return result;
	}

	@Override
	public boolean isCompatible(@Nullable Object object) {
		return object instanceof SqmQueryGroup<?> that
			&& super.isCompatible( that )
			&& this.setOperator == that.setOperator
			&& SqmCacheable.areCompatible( this.queryParts, that.queryParts );
	}

	@Override
	public int cacheHashCode() {
		int result = super.cacheHashCode();
		result = 31 * result + SqmCacheable.cacheHashCode( queryParts );
		result = 31 * result + setOperator.hashCode();
		return result;
	}
}

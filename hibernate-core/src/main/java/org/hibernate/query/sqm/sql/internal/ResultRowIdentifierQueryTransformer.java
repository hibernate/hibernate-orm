package org.hibernate.query.sqm.sql.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.query.cte.CteContainer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryTransformer;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.results.internal.ResultRowIdentifierSelection;
import org.hibernate.type.BasicType;

/// Selects the identifiers of the entities which make up a row of a query, that
/// is, of every element of its from clause but those fetched by a join of a
/// collection, as the identifier of the row. A fetch join never changes the
/// number of results of a query, and so the rows which a fetch join adds to a
/// row of the query, which repeat these identifiers, are merged into one result.
///
/// The query is also ordered by these identifiers, after the order which it
/// specifies, but before any ordering by the elements of a fetched collection,
/// so that the rows which a fetch join adds to a row of the query are read
/// together with it, as scrolling the results requires.
///
/// This is used when the rows of the query can't be numbered in a derived table,
/// and so the query is read in full, and paginated in memory.
///
/// @see CollectionFetchPaginationQueryTransformer
public class ResultRowIdentifierQueryTransformer implements QueryTransformer {
	private final List<TableGroup> tableGroups;
	private final List<EntityMappingType> entities;

	private ResultRowIdentifierQueryTransformer(
			@Nonnull List<TableGroup> tableGroups,
			@Nonnull List<EntityMappingType> entities) {
		this.tableGroups = tableGroups;
		this.entities = entities;
	}

	/// A transformer which identifies the rows made up of the given elements of
	/// the from clause, or `null` if the rows can't be identified, since an
	/// element which might multiply them has no identifier: a collection of
	/// embeddable or basic values, or a root which is not an entity.
	public static @Nullable ResultRowIdentifierQueryTransformer create(
			@Nonnull List<SqmFrom<?, ?>> elementsOfRows,
			@Nonnull FromClauseAccess fromClauseAccess,
			@Nonnull MappingMetamodelImplementor metamodel) {
		final List<TableGroup> tableGroups = new ArrayList<>( elementsOfRows.size() );
		final List<EntityMappingType> entities = new ArrayList<>( elementsOfRows.size() );
		for ( var element : elementsOfRows ) {
			final var entity = metamodel.findEntityDescriptor(
					element.getReferencedPathSource().getBindableJavaType() );
			if ( entity == null ) {
				if ( element instanceof SqmAttributeJoin<?, ?> join && !join.getAttribute().isCollection() ) {
					// an embedded value never multiplies the rows
					continue;
				}
				return null;
			}
			final var tableGroup = fromClauseAccess.findTableGroup( element.getNavigablePath() );
			if ( tableGroup == null ) {
				return null;
			}
			tableGroups.add( tableGroup );
			entities.add( entity );
		}
		return new ResultRowIdentifierQueryTransformer( tableGroups, entities );
	}

	@Override
	public @Nonnull QuerySpec transform(
			@Nullable CteContainer cteContainer,
			@Nonnull QuerySpec querySpec,
			@Nonnull SqmToSqlAstConverter converter) {
		if ( querySpec.getSelectClause().isDistinct() ) {
			// the identifiers would defeat the distinct
			return querySpec;
		}
		final var selectClause = querySpec.getSelectClause();
		final List<SortSpecification> identifierSortSpecifications = new ArrayList<>();
		for ( int i = 0; i < tableGroups.size(); i++ ) {
			final var tableGroup = tableGroups.get( i );
			entities.get( i ).getIdentifierMapping().forEachSelectable( (index, selectable) -> {
				final var column = new ColumnReference(
						tableGroup.resolveTableReference(
								tableGroup.getNavigablePath(),
								selectable.getContainingTableExpression()
						),
						selectable
				);
				int jdbcPosition = 1;
				for ( var selection : selectClause.getSqlSelections() ) {
					if ( !selection.isVirtual() ) {
						jdbcPosition++;
					}
				}
				selectClause.addSqlSelection( new ResultRowIdentifierSelection(
						jdbcPosition,
						selectClause.getSqlSelections().size(),
						column,
						(BasicType<?>) selectable.getJdbcMapping()
				) );
				if ( !isOrderedBy( querySpec.getSortSpecifications(), column ) ) {
					identifierSortSpecifications.add( new SortSpecification( column, SortDirection.ASCENDING ) );
				}
			} );
		}
		addSortSpecifications( querySpec, identifierSortSpecifications );
		return querySpec;
	}

	private static void addSortSpecifications(
			@Nonnull QuerySpec querySpec,
			@Nonnull List<SortSpecification> identifierSortSpecifications) {
		final var sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications == null || sortSpecifications.isEmpty() ) {
			identifierSortSpecifications.forEach( querySpec::addSortSpecification );
		}
		else {
			final Set<String> fetchedAliases = new HashSet<>();
			for ( var root : querySpec.getFromClause().getRoots() ) {
				collectFetchedCollectionAliases( root, fetchedAliases );
			}
			int index = 0;
			for ( int i = 0; i < sortSpecifications.size(); i++ ) {
				if ( !referencesAnyAlias( sortSpecifications.get( i ).getSortExpression(), fetchedAliases ) ) {
					index = i + 1;
				}
			}
			sortSpecifications.addAll( index, identifierSortSpecifications );
		}
	}

	private static boolean isOrderedBy(
			@Nullable List<SortSpecification> sortSpecifications,
			@Nonnull Expression column) {
		if ( sortSpecifications != null ) {
			for ( var sortSpecification : sortSpecifications ) {
				if ( isSameColumn( sortSpecification.getSortExpression(), column ) ) {
					return true;
				}
			}
		}
		return false;
	}

	/// Whether the given expressions are the same column of the same table, even
	/// when one wraps the column, or refers to the item of the select list which
	/// selects it.
	public static boolean isSameColumn(@Nonnull Expression expression, @Nonnull Expression column) {
		final var reference = expression.getColumnReference();
		final var other = column.getColumnReference();
		return reference != null && other != null
			&& Objects.equals( reference.getQualifier(), other.getQualifier() )
			&& reference.getColumnExpression().equals( other.getColumnExpression() );
	}

	/// Whether the given expression refers to a table with one of the given aliases.
	public static boolean referencesAnyAlias(@Nonnull Expression expression, @Nonnull Set<String> aliases) {
		return CollectionFetchPaginationQueryTransformer.sqlAstReferencesAnyAlias( expression, aliases, null );
	}

	/// Collects the aliases of the tables of every fetched collection which is
	/// joined to the given table group, and of whatever is joined to them.
	public static void collectFetchedCollectionAliases(@Nonnull TableGroup group, @Nonnull Set<String> aliases) {
		for ( var join : group.getTableGroupJoins() ) {
			final var joined = join.getJoinedGroup();
			if ( joined.isFetched() && joined instanceof PluralTableGroup ) {
				CollectionFetchPaginationQueryTransformer.collectAliases( joined, aliases );
			}
			else {
				collectFetchedCollectionAliases( joined, aliases );
			}
		}
		for ( var join : group.getNestedTableGroupJoins() ) {
			collectFetchedCollectionAliases( join.getJoinedGroup(), aliases );
		}
	}
}

package org.hibernate.query.sqm.sql.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.internal.ManyToManyCollectionPart;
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

import static org.hibernate.query.sqm.sql.internal.CollectionFetchPaginationQueryTransformer.isBag;

/// Selects the identifiers of the elements which make up a row of a query, that
/// is, of every element of its from clause but those fetched by a join of a
/// collection, as the identifier of the row. A fetch join never changes the
/// number of results of a query, and so the rows which a fetch join adds to a
/// row of the query, which repeat these identifiers, are merged into one result.
///
/// An entity is identified by its identifier, and an element of a collection
/// which has a collection table by a key of the row of that table which holds
/// it, see [#collectionRowKey].
///
/// The query is also ordered by these identifiers, after the order which it
/// specifies, but before any ordering by the elements of a fetched collection,
/// so that the rows which a fetch join adds to a row of the query are read
/// together with it, as scrolling the results requires.
///
/// This is used when the rows of the query are not numbered in a derived table.
/// When the query is paginated, and the database cannot number its rows, its
/// pagination is applied in a derived table, if possible, which then holds
/// these identifiers in place of a row number, or else the query is read in
/// full, and paginated in memory. When the identifiers
/// [don't identify the rows][#getUnidentifiedRowsReason], the rows must be
/// numbered instead, and a database which cannot number them rejects the query.
///
/// @see CollectionFetchPaginationQueryTransformer
/// @see org.hibernate.query.sqm.sql.spi.BaseSqmToSqlAstConverter#identifiesFetchedRows
public class ResultRowIdentifierQueryTransformer implements QueryTransformer {
	private final List<RowElement> elements;
	private final @Nullable String unidentifiedRowsReason;

	/// An element of the from clause which belongs to the rows of the query, and
	/// the part whose columns identify it: the identifier of an entity, or a key
	/// of a row of the table of a collection.
	private record RowElement(@Nonnull TableGroup tableGroup, @Nonnull ModelPart identifier) {
	}

	private ResultRowIdentifierQueryTransformer(
			@Nonnull List<RowElement> elements,
			@Nullable String unidentifiedRowsReason) {
		this.elements = elements;
		this.unidentifiedRowsReason = unidentifiedRowsReason;
	}

	/// A transformer which identifies the rows made up of the given elements of
	/// the from clause, or `null` if the rows can't be identified, since an
	/// element which might multiply them is neither an entity nor an element of
	/// a collection: a root or join which is a subquery or a function.
	public static @Nullable ResultRowIdentifierQueryTransformer create(
			@Nonnull List<SqmFrom<?, ?>> elementsOfRows,
			@Nonnull FromClauseAccess fromClauseAccess,
			@Nonnull MappingMetamodelImplementor metamodel) {
		return create( elementsOfRows, List.of(), fromClauseAccess, metamodel );
	}

	/// A transformer which identifies the rows made up of the given elements of
	/// the from clause, and of the given implicit joins of collections, which are
	/// joins of the rows of the query, but not elements of its from clause, or
	/// `null` if the rows can't be identified.
	public static @Nullable ResultRowIdentifierQueryTransformer create(
			@Nonnull List<SqmFrom<?, ?>> elementsOfRows,
			@Nonnull Collection<PluralTableGroup> implicitJoins,
			@Nonnull FromClauseAccess fromClauseAccess,
			@Nonnull MappingMetamodelImplementor metamodel) {
		final List<RowElement> elements = new ArrayList<>( elementsOfRows.size() + implicitJoins.size() );
		String unidentifiedRowsReason = null;
		for ( var element : elementsOfRows ) {
			final var tableGroup = fromClauseAccess.findTableGroup( element.getNavigablePath() );
			if ( tableGroup instanceof PluralTableGroup pluralTableGroup
					&& !pluralTableGroup.getModelPart().getCollectionDescriptor().isOneToMany() ) {
				final String reason = addCollectionRow( pluralTableGroup, elements );
				if ( unidentifiedRowsReason == null ) {
					unidentifiedRowsReason = reason;
				}
			}
			else {
				final var entity = metamodel.findEntityDescriptor(
						element.getReferencedPathSource().getBindableJavaType() );
				if ( entity == null ) {
					if ( element instanceof SqmAttributeJoin<?, ?> join && !join.getAttribute().isCollection() ) {
						// an embedded value never multiplies the rows
						continue;
					}
					return null;
				}
				if ( tableGroup == null ) {
					return null;
				}
				elements.add( new RowElement( tableGroup, entity.getIdentifierMapping() ) );
			}
		}
		for ( var implicitJoin : implicitJoins ) {
			final var collection = implicitJoin.getModelPart();
			if ( !collection.getCollectionDescriptor().isOneToMany() ) {
				final String reason = addCollectionRow( implicitJoin, elements );
				if ( unidentifiedRowsReason == null ) {
					unidentifiedRowsReason = reason;
				}
			}
			else if ( collection.getElementDescriptor() instanceof EntityValuedModelPart element ) {
				// each element of the association is a row of the join
				elements.add( new RowElement(
						implicitJoin,
						element.getEntityMappingType().getIdentifierMapping()
				) );
			}
			else {
				return null;
			}
		}
		return new ResultRowIdentifierQueryTransformer( elements, unidentifiedRowsReason );
	}

	/// Add the row of the collection table of the given join of a collection to
	/// the given elements of the rows of the query, since each row of the table
	/// is a row of the join.
	///
	/// @return why nothing identifies a row of the collection table, or `null`
	///         if the row was added
	private static @Nullable String addCollectionRow(
			@Nonnull PluralTableGroup tableGroup,
			@Nonnull List<RowElement> elements) {
		final var collection = tableGroup.getModelPart();
		final var key = collectionRowKey( collection );
		if ( key != null ) {
			elements.add( new RowElement( tableGroup, key ) );
			return null;
		}
		else {
			return isBag( collection.getCollectionDescriptor().getCollectionSemantics()
					.getCollectionClassification() )
					? "joins a collection which may hold an element more than once"
					: "joins a collection whose index or element cannot be compared";
		}
	}

	/// The part of the given collection, which has a collection table, whose
	/// columns identify a row of that table, along with the identifier of the
	/// owner of the collection, or `null` if nothing identifies a row. Except
	/// for a bag, this is the part by which a row of the collection is updated
	/// or deleted:
	///
	/// - the table of a collection with a collection id has a surrogate key,
	/// - a list or map has one row for each of its indexes or keys,
	/// - a set, or a list or map whose index or key is not a column of the
	///   table, but is computed from the element, holds an element just once,
	///   and
	/// - so does a bag of entities whose table has a
	///   [unique key on the element][ManyToManyCollectionPart#isUnique], as a
	///   one-to-many association which is mapped to a join table has.
	///
	/// Any other bag with no collection id may hold the same element twice, in
	/// two rows which don't differ in any column. An index, a key, or an element
	/// which is not an entity only identifies a row if its columns have types
	/// which the database can order, with values which Java can compare.
	private static @Nullable ModelPart collectionRowKey(@Nonnull PluralAttributeMapping collection) {
		final var collectionIdentifier = collection.getIdentifierDescriptor();
		if ( collectionIdentifier != null ) {
			return isComparable( collectionIdentifier ) ? collectionIdentifier : null;
		}
		final var persister = collection.getCollectionDescriptor();
		if ( isBag( persister.getCollectionSemantics().getCollectionClassification() ) ) {
			return collection.getElementDescriptor() instanceof ManyToManyCollectionPart element
				&& element.isUnique()
					? element
					: null;
		}
		final var index = collection.getIndexDescriptor();
		final var key =
				index != null
					&& persister instanceof CollectionMutationTarget target
					&& target.hasPhysicalIndexColumn()
						? index
						: collection.getElementDescriptor();
		return key instanceof ManyToManyCollectionPart || isComparable( key ) ? key : null;
	}

	/// Whether every column of the given part of a collection can be ordered by
	/// the database, and has values which are equal in Java just when they are
	/// equal in the database.
	private static boolean isComparable(@Nonnull ModelPart part) {
		final boolean[] comparable = { true };
		part.forEachSelectable( (index, selectable) -> {
			if ( selectable.isFormula() || !selectable.getJdbcMapping().getJdbcType().isComparable() ) {
				comparable[0] = false;
			}
		} );
		return comparable[0];
	}

	/// Why the identifiers of the elements which make up a row of the query don't
	/// identify the row, or `null` if they do, so that no two rows of the query
	/// have the same identifiers. They don't identify the row when the query joins
	/// a collection which has a collection table with [no key][#collectionRowKey].
	public @Nullable String getUnidentifiedRowsReason() {
		return unidentifiedRowsReason;
	}

	/// The columns which hold the identifiers of the elements which make up a row.
	@Nonnull List<ColumnReference> identifierColumns() {
		final List<ColumnReference> columns = new ArrayList<>();
		for ( var element : elements ) {
			final var tableGroup = element.tableGroup();
			if ( element.identifier() instanceof ManyToManyCollectionPart association ) {
				// the foreign key in the collection table identifies the element,
				// or the key of a map, without a join of the table of the entity
				final var foreignKey = association.getForeignKeyDescriptor();
				final var keyTable = tableGroup.resolveTableReference(
						tableGroup.getNavigablePath(),
						foreignKey.getKeyTable()
				);
				foreignKey.getKeyPart().forEachSelectable( (index, selectable) ->
						columns.add( new ColumnReference( keyTable, selectable ) ) );
			}
			else {
				element.identifier().forEachSelectable( (index, selectable) ->
						columns.add( new ColumnReference(
								tableGroup.resolveTableReference(
										tableGroup.getNavigablePath(),
										selectable.getContainingTableExpression()
								),
								selectable
						) )
				);
			}
		}
		return columns;
	}

	/// Scrolling orders by the row identifier after checking the explicit
	/// ordering of the query, before any ordering from a collection mapping.
	public @Nonnull QuerySpec identifyRowsForScroll(
			@Nullable CteContainer cteContainer,
			@Nonnull QuerySpec querySpec,
			@Nonnull SqmToSqlAstConverter converter
	) {
		for ( var column : identifierColumns() ) {
			addResultRowIdentifierSelection( querySpec, column );
		}
		return querySpec;
	}

	@Override
	public @Nonnull QuerySpec transform(
			@Nullable CteContainer cteContainer,
			@Nonnull QuerySpec querySpec,
			@Nonnull SqmToSqlAstConverter converter) {
		// Ordering by the position of an entity already orders by its
		// identifier, as one of the columns of the tuple.
		CollectionFetchPaginationQueryTransformer.flattenSortSpecifications( querySpec );
		final List<SortSpecification> identifierSortSpecifications = new ArrayList<>();
		for ( var column : identifierColumns() ) {
			addResultRowIdentifierSelection( querySpec, column );
			if ( !isOrderedBy( querySpec.getSortSpecifications(), column ) ) {
				identifierSortSpecifications.add( new SortSpecification( column, SortDirection.ASCENDING ) );
			}
		}
		addSortSpecifications( querySpec, identifierSortSpecifications );
		return querySpec;
	}

	/// Add a selection of the given column which identifies, along with the other
	/// such selections, the row of the query to which a row of the result belongs.
	static void addResultRowIdentifierSelection(@Nonnull QuerySpec querySpec, @Nonnull ColumnReference column) {
		addResultRowIdentifierSelection( querySpec, column, (BasicType<?>) column.getJdbcMapping() );
	}

	/// Mark the selection which the given query makes of the given column as one
	/// which identifies, along with the other such selections, the row of the
	/// query to which a row of the result belongs. A selection of the column is
	/// added only if the query does not select it already, since an operand of a
	/// set operation must not select a column twice on a database where
	/// [query-group branches may not repeat a select item]
	/// [org.hibernate.dialect.sql.ast.spi.SetOperationSupport.Capability#DUPLICATE_SELECT_ITEMS].
	static void identifyResultRowBySelection(@Nonnull QuerySpec querySpec, @Nonnull ColumnReference column) {
		final var selections = querySpec.getSelectClause().getSqlSelections();
		for ( int i = 0; i < selections.size(); i++ ) {
			final var selection = selections.get( i );
			if ( !selection.isVirtual() && column.equals( selection.getExpression() ) ) {
				selections.set( i, new ResultRowIdentifierSelection( selection ) );
				return;
			}
		}
		addResultRowIdentifierSelection( querySpec, column );
	}

	/// Add a selection of the given expression which identifies, along with the
	/// other such selections, the row of the query to which a row of the result
	/// belongs.
	static void addResultRowIdentifierSelection(
			@Nonnull QuerySpec querySpec,
			@Nonnull Expression expression,
			@Nonnull BasicType<?> type) {
		final var selectClause = querySpec.getSelectClause();
		int jdbcPosition = 1;
		for ( var selection : selectClause.getSqlSelections() ) {
			if ( !selection.isVirtual() ) {
				jdbcPosition++;
			}
		}
		selectClause.addSqlSelection( new ResultRowIdentifierSelection(
				jdbcPosition,
				selectClause.getSqlSelections().size(),
				expression,
				type
		) );
	}

	private static void addSortSpecifications(
			@Nonnull QuerySpec querySpec,
			@Nonnull List<SortSpecification> identifierSortSpecifications) {
		final var sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications == null || sortSpecifications.isEmpty() ) {
			identifierSortSpecifications.forEach( querySpec::addSortSpecification );
		}
		else {
			final var fetchedAliases = fetchedCollectionAliases( querySpec );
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

	/// The aliases of the tables of every fetched collection in the given
	/// query, and of whatever is joined to them.
	public static Set<String> fetchedCollectionAliases(@Nonnull QuerySpec querySpec) {
		final var aliases = new HashSet<String>();
		for ( var root : querySpec.getFromClause().getRoots() ) {
			collectFetchedCollectionAliases( root, aliases );
		}
		return aliases;
	}

	private static void collectFetchedCollectionAliases(@Nonnull TableGroup group, @Nonnull Set<String> aliases) {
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

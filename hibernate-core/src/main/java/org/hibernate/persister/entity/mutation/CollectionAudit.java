package org.hibernate.persister.entity.mutation;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.LockOptions;
import org.hibernate.audit.ModificationType;
import org.hibernate.dialect.jdbc.spi.InsertSelectExecution;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.Expectation;
import org.hibernate.loader.ast.internal.LoaderSqlAstCreationState;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.mutation.BulkAuditMapping.Column;
import org.hibernate.query.sqm.SetOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SimpleFromClauseAccessImpl;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.from.DerivedTableReference;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.results.graph.internal.ImmutableFetchList;

import static org.hibernate.dialect.function.spi.WindowFunctionSupport.Feature.PARTITION_BY;
import static org.hibernate.dialect.sql.ast.spi.SubquerySupport.Feature.MUTATION_TARGET_REFERENCE;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.metamodel.CollectionClassification.BAG;
import static org.hibernate.persister.entity.mutation.BulkStatement.and;
import static org.hibernate.persister.entity.mutation.BulkStatement.column;
import static org.hibernate.persister.entity.mutation.BulkStatement.equal;
import static org.hibernate.persister.entity.mutation.BulkStatement.isNull;
import static org.hibernate.persister.entity.mutation.BulkStatement.not;
import static org.hibernate.persister.entity.mutation.BulkStatement.notEqual;
import static org.hibernate.persister.entity.mutation.BulkStatement.table;

/// Copies changed rows of a collection role at transaction completion. The two
/// arms of the insert see the same state, even when an element of a bag has
/// both additions and deletions in the same revision.
@Internal
public final class CollectionAudit extends CollectionAuditRows {
	private final CollectionPersister persister;
	private final String tableName;
	private final List<JdbcParameter> key;
	private final boolean bag;

	private CollectionAudit(@Nonnull CollectionPersister persister, @Nonnull AuditStatements changeset) {
		super( changeset, BulkAuditMapping.collectionTable(
				persister.getAttributeMapping(),
				castNonNull( persister.getAttributeMapping().getAuditMapping() )
		) );
		this.persister = persister;
		tableName = BulkAuditMapping.collectionTableName( persister );
		key = collection.keyColumns().stream().map( c -> statement.parameter( null, c.type() ) ).toList();
		// A child row with the foreign key occurs at most once, even in a Java bag.
		bag = !persister.isOneToMany() && persister.getCollectionSemantics().getCollectionClassification() == BAG;
	}

	@Nonnull
	public static List<EntityKey> write(
			@Nonnull CollectionPersister persister,
			@Nonnull Map<CollectionKey, EntityKey> owners,
			boolean checkForChanges,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var factory = session.getFactory();
		final var mapping = castNonNull( persister.getAttributeMapping().getAuditMapping() );
		final var timestamp = AuditStatements.timestampFunction( factory, mapping, persister.getRole() );
		final var statement = new BulkStatement( factory, persister.getOwnerEntityPersister() );
		final var audit = new CollectionAudit( persister, new AuditStatements( statement, timestamp, session ) );
		return audit.copyChanges( owners, checkForChanges, session );
	}

	@Nonnull
	private List<EntityKey> copyChanges(
			@Nonnull Map<CollectionKey, EntityKey> owners,
			boolean checkForChanges,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var source = bag && canPartition() ? bagChanges()
				: new QueryGroup( false, SetOperator.UNION_ALL, List.of( additions(), removals() ) );
		final var entries = owners.entrySet().iterator();
		final List<EntityKey> changed = new ArrayList<>();
		final List<CollectionKey> batch = new ArrayList<>();
		if ( checkForChanges ) {
			final var first = firstChange( source, entries, session );
			if ( first == null ) {
				return List.of();
			}
			// This copy can be batched since we already know it changes the owner.
			batch.add( first.getKey() );
			if ( first.getValue() != null ) {
				changed.add( first.getValue() );
			}
		}

		final Map<CollectionKey, EntityKey> conditional = new LinkedHashMap<>();
		entries.forEachRemaining( entry -> {
			if ( entry.getValue() == null ) {
				batch.add( entry.getKey() );
			}
			else {
				conditional.put( entry.getKey(), entry.getValue() );
			}
		} );

		final var insert = statement.translate( insert( source ) );
		final var size = session.getConfiguredJdbcBatchSize();
		final int batchSize = size == null ? 0 : size;
		final boolean canBatch = session.getJdbcServices().getDialect().supports( InsertSelectExecution.BATCH );
		executeBatch( insert, batch, canBatch ? batchSize : 0, session );

		if ( !conditional.isEmpty() ) {
			copyConditional( insert, conditional, session );
			changed.addAll( conditional.values() );
		}

		final var end = collection.invalidatingChangesetIdMapping();
		if ( end != null && ( !batch.isEmpty() || !conditional.isEmpty() ) ) {
			final var toClose = new ArrayList<>( batch );
			toClose.addAll( conditional.keySet() );
			executeBatch( statement.translate( closePreviousRows( end ) ), toClose, batchSize, session );
		}
		return changed;
	}

	/// Consume keys up to and including the first change before allocating a changeset.
	@Nullable
	private Map.Entry<CollectionKey, EntityKey> firstChange(
			@Nonnull QueryPart source,
			@Nonnull Iterator<Map.Entry<CollectionKey, EntityKey>> entries,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var check = statement.existenceCheck( source, session );
		while ( entries.hasNext() ) {
			final var entry = entries.next();
			bind( entry.getKey(), session );
			if ( check.getAsBoolean() ) {
				return entry;
			}
		}
		return null;
	}

	/// Keep only the owners whose collections changed. A JDBC batch may
	/// return SUCCESS_NO_INFO, so execute each copy individually.
	private void copyConditional(
			@Nonnull JdbcOperationQueryMutation insert,
			@Nonnull Map<CollectionKey, EntityKey> pending,
			@Nonnull SharedSessionContractImplementor session
	) {
		final var keys = pending.keySet().iterator();
		statement.executeBatch(
				insert,
				collection.auditTableName(),
				pending.size(),
				0,
				() -> bind( keys.next(), session ),
				(count, prepared, position, sql) -> {
					if ( count <= 0 ) {
						keys.remove();
					}
				},
				session
		);
	}

	private void bind(@Nonnull CollectionKey owner, @Nonnull SharedSessionContractImplementor session) {
		persister.getAttributeMapping().getKeyDescriptor().getKeyPart().decompose(
				owner.getKey(),
				(index, value, mapping) -> statement.bind( key.get( index ), value ),
				session
		);
	}

	private void executeBatch(
			@Nonnull JdbcOperationQueryMutation operation,
			@Nonnull List<CollectionKey> keys,
			int batchSize,
			@Nonnull SharedSessionContractImplementor session
	) {
		if ( !keys.isEmpty() ) {
			final var iterator = keys.iterator();
			statement.executeBatch(
					operation,
					collection.auditTableName(),
					keys.size(),
					batchSize,
					() -> bind( iterator.next(), session ),
					Expectation.None.INSTANCE,
					session
			);
		}
	}

	@Nonnull
	private InsertSelectStatement insert(@Nonnull QueryPart source) {
		final var target = table( collection.auditTableName(), InsertSelectStatement.DEFAULT_ALIAS );
		final var insert = new InsertSelectStatement( target, List.of() );
		for ( var column : collection.columns() ) {
			insert.addTargetColumnReference( column.reference( target ) );
		}
		insert.addTargetColumnReference( column( target, collection.modificationTypeMapping() ) );
		insert.addTargetColumnReference( column( target, collection.changesetIdMapping() ) );
		source.visitQuerySpecs( query -> query.getSelectClause().addSqlSelection(
				changeset.value( collection.changesetIdMapping() )
		) );
		insert.setSourceSelectStatement( source );
		return insert;
	}

	@Nonnull
	private NamedTableReference liveTable(@Nonnull QuerySpec query) {
		if ( persister.isOneToMany()
				&& ( persister.hasWhereRestrictions() || persister.getElementPersister().getDiscriminatorMapping() != null ) ) {
			return restrictedElementTable( query );
		}
		final var live = table( tableName, "c" );
		query.getFromClause().addRoot( statement.tableGroup( live ) );
		return live;
	}

	/// Several collections may share a foreign key. Apply the discriminator
	/// and static restrictions independently of filters enabled in the session.
	@Nonnull
	private NamedTableReference restrictedElementTable(@Nonnull QuerySpec query) {
		final var factory = persister.getFactory();
		final var state = new LoaderSqlAstCreationState(
				query,
				new SqlAliasBaseManager(),
				new SimpleFromClauseAccessImpl(),
				LockOptions.NONE,
				(parent, creationState) -> ImmutableFetchList.EMPTY,
				false,
				new LoadQueryInfluencers( factory ),
				factory.getSqlTranslationEngine()
		);
		final var element = persister.getElementPersister();
		final var group = element.createRootTableGroup(
				true,
				new NavigablePath( element.getEntityName() ),
				null,
				null,
				() -> query::applyPredicate,
				state
		);
		query.getFromClause().addRoot( group );
		final var live = (NamedTableReference) group.resolveTableReference( element.getTableName() );
		// The root table group already contributed the discriminator predicate.
		persister.applyWhereRestrictions( query::applyPredicate, group, true, null );
		return live;
	}

	@Nonnull
	private QuerySpec select(
			@Nonnull QuerySpec query,
			@Nonnull NamedTableReference source,
			@Nonnull Expression type,
			@Nullable Predicate restriction
	) {
		final var select = query.getSelectClause();
		for ( var column : collection.columns() ) {
			select.addSqlSelection( column.reference( source ) );
		}
		select.addSqlSelection( type );
		final var match = AuditStatements.matchingKey( collection.keyColumns(), source, key );
		query.applyPredicate( restriction == null ? match : and( match, restriction ) );
		return query;
	}

	@Nonnull
	private QuerySpec additions() {
		final var query = new QuerySpec( false );
		final var live = liveTable( query );
		final var type = collection.modificationTypeMapping();
		final var add = changeset.modificationType( ModificationType.ADD, type );
		final Expression modification;
		if ( collection.indexedElementCollection() ) {
			// An occupied slot with a different value receives a MOD.
			final var kind = new CaseSearchedExpression( (BasicValuedMapping) type.getJdbcMapping() );
			kind.when(
					previouslyPresent( live, collection.identityColumns() ),
					changeset.modificationType( ModificationType.MOD, type )
			);
			kind.otherwise( add );
			modification = kind;
		}
		else {
			modification = add;
		}
		return select(
				query,
				live,
				modification,
				bag ? countChanged( live ) : not( previouslyPresent( live, collection.columns() ) )
		);
	}

	@Nonnull
	private QuerySpec removals() {
		final var old = table( collection.auditTableName(), "s" );
		// Only an indexed element collection records a replacement as MOD.
		// Reusing an identifier bag row for another value needs both DEL and ADD.
		final var columns = collection.indexedElementCollection()
				? collection.identityColumns()
				: collection.columns();
		final var removed = bag ? countChanged( old ) : not( currentlyPresent( old, columns ) );
		return select(
				statement.from( old ),
				old,
				changeset.modificationType( ModificationType.DEL, collection.modificationTypeMapping() ),
				and( active( old ), removed )
		);
	}

	@Nonnull
	private Predicate currentlyPresent(@Nonnull NamedTableReference old, @Nonnull List<Column> columns) {
		final var query = new QuerySpec( false );
		final var live = liveTable( query );
		return statement.exists( query, match( live, old, columns ) );
	}

	@Nonnull
	private Predicate previouslyPresent(@Nonnull NamedTableReference live, @Nonnull List<Column> columns) {
		final var old = table( collection.auditTableName(), "p" );
		return statement.exists( statement.from( old ), and( match( old, live, columns ), active( old ) ) );
	}

	@Nonnull
	private Predicate active(@Nonnull NamedTableReference old) {
		final var end = collection.invalidatingChangesetIdMapping();
		return and( end == null ? latest( old ) : isNull( column( old, end ) ), notDeleted( old ) );
	}

	private boolean canPartition() {
		if ( !persister.getFactory().getJdbcServices().getDialect().getWindowFunctionSupport().supports( PARTITION_BY ) ) {
			return false;
		}
		for ( var column : collection.columns() ) {
			// A dialect may emulate equality for types it cannot group by.
			final var jdbcType = column.type().getJdbcType();
			if ( jdbcType.isJson() || jdbcType.isXml() || jdbcType.isLob() ) {
				return false;
			}
		}
		return true;
	}

	/// Each current occurrence contributes +1, each previous occurrence -1.
	/// A nonzero sum means we must copy every occurrence of this value.
	@Nonnull
	private QuerySpec bagChanges() {
		final var type = persister.getFactory().getTypeConfiguration().getBasicTypeForJavaType( Long.class );
		final var current = table( tableName, "c" );
		final var old = table( collection.auditTableName(), "s" );
		final var positive = select(
				statement.from( current ),
				current,
				new QueryLiteral<>( 1L, type ),
				null
		);
		final var negative = select(
				statement.from( old ),
				old,
				new QueryLiteral<>( -1L, type ),
				active( old )
		);
		final var rows = new QueryGroup( false, SetOperator.UNION_ALL, List.of( positive, negative ) );
		final List<String> names = new ArrayList<>();
		for ( int i = 0; i < collection.columns().size(); i++ ) {
			names.add( "c" + i );
		}
		names.add( "sign_" );
		final var source = statement.derivedTable( rows, "v", names );
		final var sums = new QuerySpec( false );
		sums.getFromClause().addRoot( source );
		final var partition = projectColumns( sums, source.getPrimaryTableReference() );
		final var sign = column( source.getPrimaryTableReference(), "sign_", type );
		sums.getSelectClause().addSqlSelection( sign );
		sums.getSelectClause().addSqlSelection( new Over<>( aggregate( "sum", sign ), partition, List.of() ) );

		final var resultNames = new ArrayList<>( names );
		resultNames.add( "balance_" );
		final var totals = statement.derivedTable( sums, "t", resultNames );
		final var result = new QuerySpec( false );
		result.getFromClause().addRoot( totals );
		final var row = totals.getPrimaryTableReference();
		projectColumns( result, row );
		final var modificationType = collection.modificationTypeMapping();
		final var kind = new CaseSearchedExpression( (BasicValuedMapping) modificationType.getJdbcMapping() );
		kind.when(
				equal( column( row, "sign_", type ), new QueryLiteral<>( 1L, type ) ),
				changeset.modificationType( ModificationType.ADD, modificationType )
		);
		kind.otherwise( changeset.modificationType( ModificationType.DEL, modificationType ) );
		result.getSelectClause().addSqlSelection( kind );
		result.applyPredicate( notEqual( column( row, "balance_", type ), new QueryLiteral<>( 0L, type ) ) );
		return result;
	}

	@Nonnull
	private List<Expression> projectColumns(@Nonnull QuerySpec query, @Nonnull DerivedTableReference source) {
		final List<Expression> columns = new ArrayList<>( collection.columns().size() );
		for ( int i = 0; i < collection.columns().size(); i++ ) {
			final var value = column( source, source.getColumnNames().get( i ), collection.columns().get( i ).type() );
			query.getSelectClause().addSqlSelection( value );
			columns.add( value );
		}
		return columns;
	}

	/// Replacing all occurrences of a changed value keeps the latest revision
	/// sufficient to reconstruct its multiplicity, without rewriting other values.
	@Nonnull
	private Predicate countChanged(@Nonnull NamedTableReference row) {
		final var current = table( tableName, "b" );
		final var previous = table( collection.auditTableName(), "p" );
		return notEqual(
				count( current, match( current, row, collection.columns() ) ),
				count( previous, and( match( previous, row, collection.columns() ), active( previous ) ) )
		);
	}

	@Nonnull
	private SelectStatement count(@Nonnull NamedTableReference rows, @Nonnull Predicate predicate) {
		final var query = statement.from( rows );
		query.applyPredicate( predicate );
		query.getSelectClause().addSqlSelection( aggregate( "count", Star.INSTANCE ) );
		return new SelectStatement( query );
	}

	@Nonnull
	private Expression aggregate(@Nonnull String name, @Nonnull Expression argument) {
		final var factory = persister.getFactory();
		final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Long.class );
		return new SelfRenderingAggregateFunctionSqlAstExpression<>(
				name,
				(FunctionRenderer) factory.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor( name ),
				List.of( argument ),
				null,
				type,
				type
		);
	}

	@Nonnull
	private UpdateStatement closePreviousRows(@Nonnull SelectableMapping end) {
		final var old = table( collection.auditTableName(), "u" );
		final var current = table( collection.auditTableName(), "r" );
		final var revision = collection.changesetIdMapping();
		final var open = and(
				AuditStatements.matchingKey( collection.keyColumns(), old, key ),
				isNull( column( old, end ) ),
				notCurrent( old )
		);
		final var replaced = and(
				equal( column( current, revision ), changeset.value( revision ) ),
				match( current, old, collection.identityColumns() )
		);
		// Several current rows may match the same old row, for example in a bag.
		final var dialect = persister.getFactory().getJdbcServices().getDialect();
		if ( dialect.getSubquerySupport().supports( MUTATION_TARGET_REFERENCE ) ) {
			final var exists = statement.exists( statement.from( current ), replaced );
			return changeset.closeRows( old, end, and( open, exists ) );
		}
		// MySQL forbids a subquery on the target of an update.
		return new UpdateStatement(
				old,
				statement.updateFrom( old, statement.tableGroup( current ) ),
				List.of( new Assignment( column( old, end ), changeset.value( end ) ) ),
				and( open, replaced )
		);
	}
}

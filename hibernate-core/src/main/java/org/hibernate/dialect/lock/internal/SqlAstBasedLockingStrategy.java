package org.hibernate.dialect.lock.internal;

import jakarta.annotation.Nullable;
import jakarta.persistence.Timeout;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import jakarta.persistence.PessimisticLockScope;
import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.StaleObjectStateException;
import org.hibernate.dialect.lock.spi.LockingStrategy;
import org.hibernate.dialect.lock.spi.LockingStrategyException;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.exception.LockTimeoutException;
import org.hibernate.loader.ast.internal.LoaderSqlAstCreationState;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.EntityVersionMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SimpleFromClauseAccessImpl;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.internal.lock.LockingHelper;
import org.hibernate.sql.exec.internal.lock.LockingTableGroup;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.graph.internal.ImmutableFetchList;
import org.hibernate.sql.results.spi.NoRowException;
import org.hibernate.sql.results.spi.SingleResultConsumer;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * LockingStrategy implementation which uses Hibernate's SQL AST
 * mechanism for applying pessimistic locks.
 *
 * @author Steve Ebersole
 */
public class SqlAstBasedLockingStrategy implements LockingStrategy {
	private final EntityMappingType entityToLock;
	private final LockMode lockMode;
	private final PessimisticLockScope lockScope;

	public SqlAstBasedLockingStrategy(EntityPersister lockable, LockMode lockMode, PessimisticLockScope lockScope) {
		this.entityToLock = lockable.getRootEntityDescriptor();
		this.lockMode = lockMode;
		this.lockScope = lockScope;
	}

	@Override
	public void lock(
			Object id,
			Object version,
			Object object,
			Timeout timeout,
			SharedSessionContractImplementor session)
				throws StaleObjectStateException, LockingStrategyException {
		final var lockOptions = new LockOptions( lockMode );
		lockOptions.setScope( lockScope );
		lockOptions.setTimeOut( timeout.milliseconds() );

		final var lockingExecutionContext = new LockingExecutionContext( session );
		try {
			final var persister = entityToLock.getEntityPersister();
			final var versionMapping = entityToLock.getVersionMapping();
			final String versionTableName = versionMapping == null ? null : persister.physicalTableNameForMutation( versionMapping );
			if ( versionTableName != null
					&& !session.getDialect().getLockingSupport().getMetadata().supportsInnerJoins()
					&& !persister.getIdentifierTableName().equals( versionTableName ) ) {
				// Lock each row separately when the version restriction would require an unsupported join.
				for ( var table : persister.getTableMappings() ) {
					if ( table.isIdentifierTable()
							|| table.getTableName().equals( versionTableName ) ) {
						executeLock( id, version, lockOptions, table, session, lockingExecutionContext );
					}
				}
			}
			else {
				executeLock( id, version, lockOptions, null, session, lockingExecutionContext );
			}

			if ( lockOptions.getLockScope() == PessimisticLockScope.EXTENDED ) {
				SqmMutationStrategyHelper.visitCollectionTables( entityToLock, (attribute) -> {
					// The managed field may have been replaced or cleared before flush.
					final var collectionKey = LockingHelper.resolveCollectionKey( attribute, object, session );
					LockingHelper.lockCollectionTableByKey(
							attribute,
							lockMode,
							lockOptions.getTimeout(),
							collectionKey,
							lockingExecutionContext
					);
				} );
			}
		}
		catch (LockTimeoutException lockTimeout) {
			throw new PessimisticEntityLockException(
					object,
					String.format( Locale.ROOT, "Lock timeout exceeded attempting to lock row(s) for %s", object ),
					lockTimeout
			);
		}
		catch (NoRowException noRow) {
			if ( !entityToLock.optimisticLockStyle().isNone() ) {
				final String entityName = entityToLock.getEntityName();
				final var statistics = session.getFactory().getStatistics();
				if ( statistics.isStatisticsEnabled() ) {
					statistics.optimisticFailure( entityName );
				}
				throw new StaleObjectStateException( entityName, id,
						"No rows were returned from JDBC query for versioned entity" );
			}
			else {
				throw noRow;
			}
		}
	}

	private void executeLock(
			Object id,
			Object version,
			LockOptions lockOptions,
			@Nullable TableDetails table,
			SharedSessionContractImplementor session,
			LockingExecutionContext lockingExecutionContext) {
		final var factory = session.getFactory();
		final var entityPath = new NavigablePath( table == null ? entityToLock.getRootPathName() : table.getTableName() );

		final var rootQuerySpec = new QuerySpec( true );
		rootQuerySpec.applyRootPathForLocking( entityPath );

		final var idMapping = entityToLock.getIdentifierMapping();

		// NOTE: there are 2 possible ways to handle the select list for the query...
		// 		1) use normal `idMapping.createDomainResult`.  for simple ids, this is fine; however,
		//			for composite ids, this would require a proper implementation of `FetchProcessor`
		//			(the parts of the composition are considered `Fetch`es). `FetchProcessor` is not
		//			a trivial thing to implement though.  this would be the "best" approach though.
		//			look at simplifying LoaderSelectBuilder.visitFetches for reusability
		//		2) for now, we'll just manually build the selection list using "one of" the id columns
		//			and manually build a simple `BasicResult`
		final var sqlAstCreationState = new LoaderSqlAstCreationState(
				rootQuerySpec,
				new SqlAliasBaseManager(),
				new SimpleFromClauseAccessImpl(),
				lockOptions,
				// todo (db-locking) : look to simplify LoaderSelectBuilder.visitFetches for reusability
				(fetchParent, creationState) -> ImmutableFetchList.EMPTY,

				true,
				new LoadQueryInfluencers( factory ),
				factory.getSqlTranslationEngine()
		);

		final TableGroup rootTableGroup;
		final SelectableMapping firstIdColumn;
		final EntityVersionMapping versionMapping;
		final Consumer<BiConsumer<Object, SelectableMapping>> bindKeyValues;
		if ( table == null ) {
			rootTableGroup = entityToLock.createRootTableGroup(
					true,
					entityPath,
					null,
					null,
					() -> p -> {},
					sqlAstCreationState
			);
			firstIdColumn = idMapping.getSelectable( 0 );
			versionMapping = entityToLock.getVersionMapping();
			bindKeyValues = consumer -> idMapping.breakDownJdbcValues(
					id, (index, value, mapping) -> consumer.accept( value, mapping ), session );
		}
		else {
			final var keyDetails = table.getKeyDetails();
			rootTableGroup = new LockingTableGroup( new NamedTableReference( table.getTableName(), "tbl" ),
					table.getTableName(), entityToLock, keyDetails );
			firstIdColumn = keyDetails.getKeyColumn( 0 );
			final var entityVersionMapping = entityToLock.getVersionMapping();
			versionMapping = entityVersionMapping != null && table.getTableName().equals(
					entityToLock.getEntityPersister().physicalTableNameForMutation( entityVersionMapping ) )
					? entityVersionMapping : null;
			bindKeyValues = consumer -> keyDetails.breakDownKeyJdbcValues( id, consumer::accept, session );
		}
		rootQuerySpec.getFromClause().addRoot( rootTableGroup );
		sqlAstCreationState.getFromClauseAccess().registerTableGroup( entityPath, rootTableGroup );

		final var sqlExpressionResolver = sqlAstCreationState.getSqlExpressionResolver();
		sqlExpressionResolver.resolveSqlSelection(
				sqlExpressionResolver.resolveSqlExpression( rootTableGroup.getPrimaryTableReference(), firstIdColumn ),
				firstIdColumn.getJdbcMapping().getJdbcJavaType(),
				null,
				session.getTypeConfiguration()
		);
		final BasicResult<Object> idResult =
				new BasicResult<>( 0, null, firstIdColumn.getJdbcMapping() );

		final int jdbcTypeCount = idMapping.getJdbcTypeCount();
		final int jdbcParamCount = versionMapping == null ? jdbcTypeCount : jdbcTypeCount + 1;
		final var jdbcParameterBindings = new JdbcParameterBindingsImpl( jdbcParamCount );
		bindKeyValues.accept( (value, column) -> handleRestriction( value, column, rootQuerySpec,
				sqlAstCreationState, rootTableGroup, jdbcParameterBindings ) );

		if ( versionMapping != null ) {
			versionMapping.breakDownJdbcValues(
					version,
					(valueIndex, value, jdbcValueMapping) -> handleRestriction(
							value,
							jdbcValueMapping,
							rootQuerySpec,
							sqlAstCreationState,
							rootTableGroup,
							jdbcParameterBindings
					),
					session
			);
		}

		final var selectStatement = new SelectStatement( rootQuerySpec, List.of( idResult ) );
		final JdbcSelect selectOperation =
				session.getDialect().getSqlAstTranslatorFactory()
						.buildTranslator( new SqlAstTranslationRequest.Select( factory, selectStatement ) )
						.translate( jdbcParameterBindings, sqlAstCreationState );

		factory.getJdbcServices().getJdbcSelectExecutor()
				.executeQuery(
						selectOperation,
						jdbcParameterBindings,
						lockingExecutionContext,
						null,
						idResult.getResultJavaType().getJavaTypeClass(),
						1,
						SingleResultConsumer.instance()
				);
	}


	private static void handleRestriction(
			Object value,
			SelectableMapping jdbcValueMapping,
			QuerySpec rootQuerySpec,
			LoaderSqlAstCreationState sqlAstCreationState,
			TableGroup rootTableGroup,
			JdbcParameterBindings jdbcParameterBindings) {
		final var jdbcParameter = new SqlTypedMappingJdbcParameter( jdbcValueMapping );
		rootQuerySpec.applyPredicate(
				new ComparisonPredicate(
						sqlAstCreationState.getSqlExpressionResolver().resolveSqlExpression(
								rootTableGroup.resolveTableReference( jdbcValueMapping.getContainingTableExpression() ),
								jdbcValueMapping
						),
						ComparisonOperator.EQUAL,
						jdbcParameter
				)
		);

		final var jdbcMapping = jdbcValueMapping.getJdbcMapping();
		jdbcParameterBindings.addBinding( jdbcParameter, new JdbcParameterBindingImpl( jdbcMapping, value ) );
	}

}

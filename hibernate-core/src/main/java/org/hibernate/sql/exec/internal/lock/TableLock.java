package org.hibernate.sql.exec.internal.lock;


import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.AssertionFailure;
import org.hibernate.ScrollMode;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.CompositeIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.metamodel.mapping.internal.ToOneAttributeMapping;
import org.hibernate.persister.entity.UnionSubclassEntityPersister;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.UnionTableGroup;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.internal.StandardStatementCreator;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.sql.spi.mutation.TableMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.hibernate.internal.util.collections.CollectionHelper.arrayList;
import static org.hibernate.internal.util.collections.CollectionHelper.isEmpty;
import static org.hibernate.Timeouts.SKIP_LOCKED_MILLI;
import static org.hibernate.sql.exec.internal.lock.LockingLogging.LOCKING_LOGGER;


/**
 * Models a single table for which to apply locking.
 *
 * @author Steve Ebersole
 */
public class TableLock {
	private final TableDetails tableDetails;
	private final EntityMappingType entityMappingType;
	private final List<EntityKey> expectedEntityKeys;
	private final CompositeIdentifierLockResult compositeIdentifierResult;

	// Used by Hibernate Reactive
	protected final QuerySpec querySpec = new QuerySpec( true );

	// Used by Hibernate Reactive
	protected final NavigablePath rootPath;

	private final TableReference physicalTableReference;
	private final TableGroup physicalTableGroup;

	private final TableReference logicalTableReference;
	// Used by Hibernate Reactive
	protected final TableGroup logicalTableGroup;

	// Used by Hibernate Reactive
	protected final LockingCreationStates creationStates;

	// Used by Hibernate Reactive
	protected final List<ResultHandler> resultHandlers = new ArrayList<>();
	// Used by Hibernate Reactive
	protected final List<DomainResult<?>> domainResults = new ArrayList<>();

	// Used by Hibernate Reactive
	protected final JdbcParameterBindings jdbcParameterBindings;

	public TableLock(
			TableDetails tableDetails,
			EntityMappingType entityMappingType,
			List<EntityKey> entityKeys,
			SharedSessionContractImplementor session) {
		if ( LOCKING_LOGGER.isDebugEnabled() ) {
			LOCKING_LOGGER.addingTableForFollowOnLocking( tableDetails.getTableName(), entityMappingType.getEntityName() );
		}

		this.tableDetails = tableDetails;
		this.entityMappingType = entityMappingType;
		this.expectedEntityKeys = List.copyOf( entityKeys );

		rootPath = new NavigablePath( tableDetails.getTableName() );
		physicalTableReference =
				new NamedTableReference( tableDetails.getTableName(), "tbl" );
		physicalTableGroup =
				new LockingTableGroup(
						physicalTableReference,
						tableDetails.getTableName(),
						entityMappingType,
						tableDetails.getKeyDetails()
				);

		if ( entityMappingType.getEntityPersister() instanceof UnionSubclassEntityPersister usp ) {
			final var unionTableReference = new UnionTableReference(
					tableDetails.getTableName(),
					usp.getSynchronizedQuerySpaces(),
					"tbl",
					false
			);
			this.logicalTableReference = unionTableReference;
			this.logicalTableGroup = new UnionTableGroup(
					true,
					rootPath,
					unionTableReference,
					usp,
					null
			);
		}
		else {
			logicalTableReference = physicalTableReference;
			logicalTableGroup = physicalTableGroup;
		}

		querySpec.getFromClause().addRoot( physicalTableGroup );
		querySpec.applyRootPathForLocking( rootPath );

		creationStates = new LockingCreationStates(
				querySpec,
				logicalTableGroup,
				entityMappingType.getEntityPersister().getFactory()
		);

		// add the key as the first result
		if ( entityMappingType.getIdentifierMapping() instanceof CompositeIdentifierMapping compositeIdentifier ) {
			compositeIdentifierResult = new CompositeIdentifierLockResult(
					tableDetails, compositeIdentifier, physicalTableReference, rootPath.append( "{key}" ),
					creationStates, entityKeys, session );
			domainResults.add( compositeIdentifierResult );
		}
		else {
			compositeIdentifierResult = null;
			domainResults.add( tableDetails.getKeyDetails().createDomainResult(
					rootPath.append( "{key}" ),
					logicalTableReference,
					null,
					creationStates
			) );
		}

		final int expectedParamCount =
				entityKeys.size() * entityMappingType.getIdentifierMapping().getJdbcTypeCount();
		jdbcParameterBindings = new JdbcParameterBindingsImpl( expectedParamCount );

		applyKeyRestrictions( entityKeys, session );
	}

	public void applyAttribute(int index, AttributeMapping attributeMapping) {
		final var attributePath = rootPath.append( attributeMapping.getPartName() );
		final DomainResult<Object> domainResult;
		final ResultHandler resultHandler;
		if ( attributeMapping instanceof ToOneAttributeMapping toOne ) {
			domainResult =
					toOne.getForeignKeyDescriptor().getKeyPart()
							.createDomainResult(
									attributePath,
									logicalTableGroup,
									ForeignKeyDescriptor.PART_NAME,
									creationStates
							);
			resultHandler = new ToOneResultHandler( index, toOne );
		}
		else {
			domainResult =
					attributeMapping.createDomainResult(
							attributePath,
							logicalTableGroup,
							null,
							creationStates
					);
			resultHandler = new NonToOneResultHandler( index );
		}
		domainResults.add( domainResult );
		resultHandlers.add( resultHandler );
	}

	public void applyKeyRestrictions(List<EntityKey> entityKeys, SharedSessionContractImplementor session) {
		// todo (JdbcOperation) : Consider the ArraySupport multi-valued parameter strategy
		if ( entityMappingType.getIdentifierMapping().getJdbcTypeCount() == 1 ) {
			applySimpleKeyRestriction( entityKeys, session );
		}
		else {
			applyCompositeKeyRestriction( entityKeys, session );
		}
	}

	private void applySimpleKeyRestriction(List<EntityKey> entityKeys, SharedSessionContractImplementor session) {
		final var keyColumn = tableDetails.getKeyDetails().getKeyColumn( 0 );
		final var columnReference = new ColumnReference( physicalTableReference, keyColumn );

		final var restriction = new InListPredicate( columnReference );
		querySpec.applyPredicate( restriction );

		entityKeys.forEach( (entityKey) -> breakDownKeyJdbcValues(
				entityKey,
				(valueIndex, value, jdbcValueMapping) -> {
					final var jdbcMapping = jdbcValueMapping.getJdbcMapping();
					final var jdbcParameter = new SqlTypedMappingJdbcParameter( jdbcValueMapping );
					restriction.addExpression( jdbcParameter );
					jdbcParameterBindings.addBinding( jdbcParameter,
							new JdbcParameterBindingImpl( jdbcMapping, value ) );
				},
				session
		) );
	}

	private void applyCompositeKeyRestriction(List<EntityKey> entityKeys, SharedSessionContractImplementor session) {
		final var identifierMapping = entityMappingType.getIdentifierMapping();

		final ArrayList<ColumnReference> columnRefs = arrayList( tableDetails.getKeyDetails().getColumnCount() );
		tableDetails.getKeyDetails().forEachKeyColumn( (position, keyColumn) -> {
			columnRefs.add( new ColumnReference( physicalTableReference, keyColumn ) );
		} );
		final var keyRef = new SqlTuple( columnRefs, identifierMapping );

		final var restriction = new InListPredicate( keyRef );
		querySpec.applyPredicate( restriction );

		entityKeys.forEach( (entityKey) -> {
			final List<JdbcParameter> valueParams = arrayList( tableDetails.getKeyDetails().getColumnCount() );
			breakDownKeyJdbcValues(
					entityKey,
					(valueIndex, value, jdbcValueMapping) -> {
						final var jdbcMapping = jdbcValueMapping.getJdbcMapping();
						final var jdbcParameter = new SqlTypedMappingJdbcParameter( jdbcValueMapping );
						valueParams.add( jdbcParameter );
						jdbcParameterBindings.addBinding( jdbcParameter,
								new JdbcParameterBindingImpl( jdbcMapping, value ) );
					},
					session
			);
			final var valueTuple = new SqlTuple( valueParams, identifierMapping );
			restriction.addExpression( valueTuple );
		} );
	}

	private void breakDownKeyJdbcValues(
			EntityKey entityKey,
			ModelPart.JdbcValueConsumer consumer,
			SharedSessionContractImplementor session) {
		if ( compositeIdentifierResult != null ) {
			compositeIdentifierResult.forEachJdbcValue( entityKey, consumer );
		}
		else {
			entityMappingType.getIdentifierMapping().breakDownJdbcValues( entityKey.getIdentifier(), consumer, session );
		}
	}

	public void performActions(Map<Object, EntityDetails> entityDetailsMap, QueryOptions lockingQueryOptions, SharedSessionContractImplementor session) {
		final var sessionFactory = session.getSessionFactory();
		final var jdbcServices = sessionFactory.getJdbcServices();
		final var selectStatement = new SelectStatement( querySpec, domainResults );
		final List<Object[]> results =
				jdbcServices.getJdbcSelectExecutor()
						.executeQuery(
								jdbcServices.getDialect().getSqlAstTranslatorFactory()
										.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, selectStatement ) )
										.translate( jdbcParameterBindings, lockingQueryOptions ),
								jdbcParameterBindings,
								// IMPORTANT: we need a "clean" ExecutionContext to not further apply locking
								new BaseExecutionContext( session ),
								row -> row,
								Object[].class,
								StandardStatementCreator.getStatementCreator( ScrollMode.FORWARD_ONLY ),
								ListResultsConsumer.instance( ListResultsConsumer.UniqueSemantic.NONE )
						);

		final var timeout = lockingQueryOptions.getLockOptions().getTimeout();
		if ( timeout.milliseconds() == SKIP_LOCKED_MILLI ) {
			// Preserve skip-locked behavior until its separate acquisition policy is implemented.
			if ( isEmpty( results )
					&& !(tableDetails instanceof TableMapping tableMapping && tableMapping.isOptional()) ) {
				throw new AssertionFailure( "Expecting results" );
			}
		}

		final var acquiredDetails = resolveAcquiredDetails(
				entityDetailsMap, expectedEntityKeys, results, tableDetails, entityMappingType, timeout, session );
		for ( int rowIndex = 0; rowIndex < results.size(); rowIndex++ ) {
			final var row = results.get( rowIndex );
			final var entityDetails = acquiredDetails.get( rowIndex );
			for ( int i = 0; i < resultHandlers.size(); i++ ) {
				// offset 1 because of the id at position 0
				resultHandlers.get( i ).applyResult( row[i+1], entityDetails, session );
			}
		}
	}


	/// Matches and validates an entire acquisition before any reread handlers run.
	static List<EntityDetails> resolveAcquiredDetails(
			Map<Object, EntityDetails> entityDetailsMap,
			List<EntityKey> expectedEntityKeys,
			List<Object[]> results,
			TableDetails tableDetails,
			EntityMappingType entityMappingType,
			jakarta.persistence.Timeout timeout,
			SharedSessionContractImplementor session) {
		final EntityDetailsMap detailsByKey;
		if ( entityDetailsMap instanceof EntityDetailsMap indexed && indexed.hasDirectKeys() ) {
			detailsByKey = indexed;
		}
		else {
			detailsByKey = new EntityDetailsMap( session, entityMappingType.getEntityPersister() );
			entityDetailsMap.values().forEach( details -> detailsByKey.putEntityKey( details.key(), details ) );
		}
		final var acquiredDetails = new ArrayList<EntityDetails>( results.size() );
		final var acquired = new boolean[detailsByKey.positionCount()];
		boolean unexpectedIdentity = false;
		java.util.HashSet<EntityKey> unexpectedKeys = null;
		for ( var row : results ) {
			final var key = session.generateEntityKey( row[0], entityMappingType.getEntityPersister() );
			final var indexed = detailsByKey.getEntityKey( key );
			final var details = indexed == null ? null : indexed.details;
			if ( details == null ) {
				unexpectedIdentity = true;
			}
			if ( indexed != null ) {
				acquired[indexed.position] = true;
			}
			else {
				if ( unexpectedKeys == null ) {
					unexpectedKeys = new java.util.HashSet<>();
				}
				unexpectedKeys.add( key );
			}
			acquiredDetails.add( details );
		}
		final var unexpectedAcquired = unexpectedKeys;
		LockingHelper.validateAcquiredIdentities(
				tableDetails, entityMappingType, expectedEntityKeys,
				key -> {
					final var indexed = detailsByKey.getEntityKey( key );
					return indexed != null ? acquired[indexed.position]
							: unexpectedAcquired != null && unexpectedAcquired.contains( key );
				}, timeout, session );
		if ( unexpectedIdentity ) {
			throw new AssertionFailure( "Acquired identity has no collected entity for '"
					+ entityMappingType.getEntityName() + "' during follow-on locking of table '"
					+ tableDetails.getTableName() + "'" );
		}
		return acquiredDetails;
	}


	// Used by Hibernate Reactive
	protected interface ResultHandler {
		void applyResult(Object state, EntityDetails entityDetails, SharedSessionContractImplementor session);
	}

	private static abstract class AbstractResultHandler implements ResultHandler {
		protected final Integer statePosition;

		public AbstractResultHandler(Integer statePosition) {
			this.statePosition = statePosition;
		}
	}

	// Used by Hibernate Reactive
	protected static class NonToOneResultHandler extends AbstractResultHandler {
		public NonToOneResultHandler(Integer statePosition) {
			super( statePosition );
		}

		@Override
		public void applyResult(Object stateValue, EntityDetails entityDetails, SharedSessionContractImplementor session) {
			applyLoadedState( entityDetails, statePosition, stateValue );
			applyModelState( entityDetails, statePosition, stateValue );
		}
	}

	// Used by Hibernate Reactive
	protected static class ToOneResultHandler extends AbstractResultHandler {
		protected final ToOneAttributeMapping toOne;

		public ToOneResultHandler(Integer statePosition, ToOneAttributeMapping toOne) {
			super( statePosition );
			this.toOne = toOne;
		}

		@Override
		public void applyResult(Object stateValue, EntityDetails entityDetails, SharedSessionContractImplementor session) {
			final Object reference;
			if ( stateValue == null ) {
				if ( !toOne.isNullable() ) {
					throw new IllegalStateException( "Retrieved key was null, but to-one is not nullable : " + toOne.getNavigableRole().getFullPath() );
				}
				else {
					reference = null;
				}
			}
			else {
				reference = session.internalLoad(
						toOne.getAssociatedEntityMappingType().getEntityName(),
						stateValue,
						false,
						toOne.isNullable()
				);
			}
			applyLoadedState( entityDetails, statePosition, reference );
			applyModelState( entityDetails, statePosition, reference );
		}
	}

	// Used by Hibernate Reactive
	protected static void applyLoadedState(EntityDetails entityDetails, Integer statePosition, Object stateValue) {
		final var entry = entityDetails.entry();
		final var loadedState = entry.getLoadedState();
		if ( loadedState != null ) {
			loadedState[statePosition] = stateValue;
		}
		else {
			if ( !entry.isReadOnly() ) {
				throw new AssertionFailure( "Expecting entity entry to be read-only - " + entityDetails.instance() );
			}
		}
	}

	// Used by Hibernate Reactive
	protected static void applyModelState(EntityDetails entityDetails, Integer statePosition, Object reference) {
		entityDetails.key().getPersister().getAttributeMapping( statePosition ).setValue( entityDetails.instance(), reference );
	}
}

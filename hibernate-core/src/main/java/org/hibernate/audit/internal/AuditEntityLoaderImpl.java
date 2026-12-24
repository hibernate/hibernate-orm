package org.hibernate.audit.internal;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.LockOptions;
import org.hibernate.audit.AuditLog;
import org.hibernate.audit.spi.AuditEntityLoader;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.LoaderSelectBuilder;
import org.hibernate.loader.ast.internal.SingleIdEntityLoaderStandardImpl;
import org.hibernate.loader.ast.spi.SingleIdEntityLoader;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.CallbackImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.spi.Callback;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerStandardImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;

import java.util.ArrayList;
import java.util.List;

/**
 * Loads a snapshot at the requested changeset using the standard single-id loader.
 * If the entity no longer exists and deletions are requested, a separate query
 * retrieves its last recorded state.
 */
public class AuditEntityLoaderImpl implements AuditEntityLoader {
	private final EntityMappingType entityMappingType;
	private final SingleIdEntityLoader<?> snapshotLoader;
	private final SelectableMapping revMapping;
	private final JdbcParametersList jdbcParams;
	private final JdbcSelect includingDeletions;

	public AuditEntityLoaderImpl(EntityMappingType entityMappingType, SessionFactoryImplementor sessionFactory) {
		this.entityMappingType = entityMappingType;

		// A custom query can read the current table, and a batch loader can return
		// a deleted snapshot already held in the audit session.
		final var influencers = new LoadQueryInfluencers( sessionFactory );
		snapshotLoader = new SingleIdEntityLoaderStandardImpl<>( entityMappingType, influencers );

		final var auditMapping = entityMappingType.getAuditMapping();
		final var revTableName = entityMappingType.getEntityPersister().getTableName();
		this.revMapping = auditMapping.getChangesetIdMapping( revTableName );

		// Build SQL AST: SELECT ... WHERE id = ? AND REV = (SELECT MAX(REV) ... WHERE REV <= ?)
		// Uses ALL_CHANGESETS so LoaderSelectBuilder doesn't add its own temporal restriction,
		// then applies the audit mapping's restriction with our own JDBC parameter.
		influencers.setTemporalIdentifier( AuditLog.ALL_CHANGESETS );
		final var paramsBuilder = JdbcParametersList.newBuilder();
		final var sqlAliasBaseManager = new SqlAliasBaseManager();
		final var sqlAst = LoaderSelectBuilder.createSelect(
				entityMappingType,
				null,
				entityMappingType.getIdentifierMapping(),
				null,
				1,
				influencers,
				LockOptions.NONE,
				paramsBuilder::add,
				sqlAliasBaseManager,
				sessionFactory
		);
		final var querySpec = sqlAst.getQueryPart().getFirstQuerySpec();
		final var rootTableGroup = querySpec.getFromClause().getRoots().get( 0 );
		final var navPath = rootTableGroup.getNavigablePath();
		final var revTableRef = rootTableGroup.resolveTableReference( navPath, revTableName );

		// Build MAX(REV) WHERE REV <= ? restriction without REVTYPE filter
		final var revParam = new SqlTypedMappingJdbcParameter( revMapping );
		paramsBuilder.add( revParam );
		final var keySelectables = new ArrayList<SelectableMapping>();
		entityMappingType.getIdentifierMapping()
				.forEachSelectable( (index, mapping) -> keySelectables.add( mapping ) );
		querySpec.applyPredicate( auditMapping.createRestriction(
				entityMappingType,
				revTableRef,
				keySelectables,
				sqlAliasBaseManager,
				revTableName,
				revParam,
				true // includeDeletions: no REVTYPE filter
		) );

		this.jdbcParams = paramsBuilder.build();
		this.includingDeletions = translate( sqlAst, sessionFactory );
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T find(
			Object id,
			Object changesetId,
			boolean includeDeletions,
			SharedSessionContractImplementor session
	) {
		// Associations may have changed since the entity's last audit row.
		final var snapshot = session.getLoadQueryInfluencers().withTemporalIdentifier(
				changesetId,
				() -> snapshotLoader.load( id, LockOptions.NONE, true, session )
		);
		return snapshot == null && includeDeletions
				? loadIncludingDeletions( id, changesetId, session )
				: (T) snapshot;
	}

	private static JdbcSelect translate(SelectStatement sqlAst, SessionFactoryImplementor sessionFactory) {
		return sessionFactory.getJdbcServices().getJdbcEnvironment()
				.getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( sessionFactory, sqlAst ) )
				.translate( null, QueryOptions.NONE );
	}

	private <T> T loadIncludingDeletions(Object id, Object changesetId, SharedSessionContractImplementor session) {
		final var bindings = new JdbcParameterBindingsImpl( jdbcParams.size() );
		int offset = bindings.registerParametersForEachJdbcValue(
				id, 0,
				entityMappingType.getIdentifierMapping(),
				jdbcParams, session
		);
		bindings.addBinding(
				jdbcParams.get( offset ),
				new JdbcParameterBindingImpl( revMapping.getJdbcMapping(), changesetId )
		);

		final var callback = new CallbackImpl();
		final List<T> list = session.getJdbcServices().getJdbcSelectExecutor().list(
				includingDeletions,
				bindings,
				new BaseExecutionContext( session ) {
					@Override
					public Object getEntityId() {
						return id;
					}

					@Override
					public EntityMappingType getRootEntityDescriptor() {
						return entityMappingType.getRootEntityDescriptor();
					}

					@Override
					public Callback getCallback() {
						return callback;
					}
				},
				RowTransformerStandardImpl.instance(),
				null,
				ListResultsConsumer.UniqueSemantic.FILTER,
				1
		);

		if ( list.isEmpty() ) {
			return null;
		}
		final T entity = list.get( 0 );
		callback.invokeAfterLoadActions( entity, entityMappingType, session );
		return entity;
	}
}

package org.hibernate.audit.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.LockOptions;
import org.hibernate.audit.spi.AuditEntityLoader;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.LoaderSelectBuilder;
import org.hibernate.loader.ast.internal.SingleIdEntityLoaderStandardImpl;
import org.hibernate.loader.ast.internal.SingleIdLoadPlan;
import org.hibernate.loader.ast.spi.SingleIdEntityLoader;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseManager;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

import java.util.ArrayList;

/**
 * Loads a snapshot at the requested changeset using the standard single-id loader.
 * If the entity no longer exists and deletions are requested, a separate query
 * retrieves its last recorded state. Both respect the filters enabled in the session.
 */
public class AuditEntityLoaderImpl implements AuditEntityLoader {
	private final EntityMappingType entityMappingType;
	private final SingleIdEntityLoader<?> snapshotLoader;

	public AuditEntityLoaderImpl(EntityMappingType entityMappingType, SessionFactoryImplementor sessionFactory) {
		this.entityMappingType = entityMappingType;

		// A custom query can read the current table, and a batch loader can return
		// a deleted snapshot already held in the audit session.
		snapshotLoader = new SingleIdEntityLoaderStandardImpl<>(
				entityMappingType,
				new LoadQueryInfluencers( sessionFactory )
		);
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

	@Nullable
	private <T> T loadIncludingDeletions(
			@Nonnull Object id,
			@Nonnull Object changesetId,
			@Nonnull SharedSessionContractImplementor session
	) {
		// SELECT ... WHERE id = ? AND REV = (SELECT MAX(REV) ... WHERE REV <= ?)
		// The audit session reads all changesets, so LoaderSelectBuilder adds its enabled
		// filters, but no temporal restriction of its own.
		final var sessionFactory = session.getFactory();
		final var identifierMapping = entityMappingType.getIdentifierMapping();
		final var auditMapping = entityMappingType.getAuditMapping();
		final var revTableName = entityMappingType.getEntityPersister().getTableName();
		final var revMapping = auditMapping.getChangesetIdMapping( revTableName );
		final var upperBound = new SessionJdbcParameter( revMapping ) {
			@Nonnull
			@Override
			protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
				return changesetId;
			}
		};
		final var paramsBuilder = JdbcParametersList.newBuilder();
		final var sqlAliasBaseManager = new SqlAliasBaseManager();
		final var sqlAst = LoaderSelectBuilder.createSelect(
				entityMappingType,
				null,
				identifierMapping,
				null,
				1,
				session.getLoadQueryInfluencers(),
				LockOptions.NONE,
				paramsBuilder::add,
				sqlAliasBaseManager,
				sessionFactory
		);
		final var querySpec = sqlAst.getQueryPart().getFirstQuerySpec();
		final var rootTableGroup = querySpec.getFromClause().getRoots().get( 0 );
		final var keySelectables = new ArrayList<SelectableMapping>();
		identifierMapping.forEachSelectable( (index, mapping) -> keySelectables.add( mapping ) );
		querySpec.applyPredicate( auditMapping.createRestriction(
				entityMappingType,
				rootTableGroup.resolveTableReference( rootTableGroup.getNavigablePath(), revTableName ),
				keySelectables,
				sqlAliasBaseManager,
				revTableName,
				upperBound,
				true // includeDeletions: no REVTYPE filter
		) );
		return new SingleIdLoadPlan<T>(
				entityMappingType,
				identifierMapping,
				sqlAst,
				paramsBuilder.build(),
				LockOptions.NONE,
				sessionFactory
		).load( id, session );
	}
}

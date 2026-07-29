package org.hibernate.query.sqm.mutation.internal.temptable;

import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.spi.TemporaryTableKind;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.mutation.internal.MutationTranslation;
import org.hibernate.query.sqm.mutation.internal.StandardMutationStrategy;
import org.hibernate.query.sqm.mutation.spi.MultiTableHandler;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;


/**
 * Strategy based on ANSI SQL's definition of a "global temporary table".
 *
 * @author Steve Ebersole
 */
public class GlobalTemporaryTableMutationStrategy extends GlobalTemporaryTableStrategy implements StandardMutationStrategy {

	public GlobalTemporaryTableMutationStrategy(EntityMappingType rootEntityDescriptor, RuntimeModelCreationContext runtimeModelCreationContext) {
		this(
				rootEntityDescriptor,
				requireGlobalTemporaryTableStrategy( runtimeModelCreationContext.getDialect() ),
				runtimeModelCreationContext
		);
	}

	private GlobalTemporaryTableMutationStrategy(
			EntityMappingType rootEntityDescriptor,
			TemporaryTableStrategy temporaryTableStrategy,
			RuntimeModelCreationContext runtimeModelCreationContext) {
		this(
				TemporaryTable.createIdTable(
						runtimeModelCreationContext.getBootModel()
								.getEntityBinding( rootEntityDescriptor.getEntityName() ),
						basename -> temporaryTableStrategy.adjustTemporaryTableName( TemporaryTable.ID_TABLE_PREFIX + basename ),
						TemporaryTableKind.GLOBAL,
						runtimeModelCreationContext.getDialect(),
						runtimeModelCreationContext
				),
				temporaryTableStrategy,
				runtimeModelCreationContext.getJdbcServices()
		);
	}

	public GlobalTemporaryTableMutationStrategy(
			TemporaryTable idTable,
			SessionFactoryImplementor sessionFactory) {
		super( idTable, sessionFactory );
	}

	public GlobalTemporaryTableMutationStrategy(
			TemporaryTable idTable,
			TemporaryTableStrategy temporaryTableStrategy,
			JdbcServices jdbcServices) {
		super( idTable, temporaryTableStrategy, jdbcServices );
	}

	@Override
	public MultiTableHandler buildMultiTableUpdateHandler(
			MutationTranslation translation,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer
	) {
		return new TableBasedUpdateHandler(
				translation,
				getTemporaryTable(),
				getTemporaryTableStrategy(),
				false,
				// generally a global temp table should already track a Connection-specific uid,
				// but just in case a particular env needs it...
				session -> session.getSessionIdentifier().toString(),
				context,
				firstJdbcParameterBindingsConsumer
		);
	}

	@Override
	public MultiTableHandler buildHandler(
			SqmDeleteStatement<?> sqmDelete,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer
	) {
		final EntityPersister rootDescriptor = context.getSession().getFactory().getMappingMetamodel()
				.getEntityDescriptor( sqmDelete.getRoot().getEntityName() );
		if ( rootDescriptor.getSoftDeleteMapping() != null ) {
			return new TableBasedSoftDeleteHandler(
					sqmDelete,
					domainParameterXref,
					getTemporaryTable(),
					getTemporaryTableStrategy(),
					false,
					// generally a global temp table should already track a Connection-specific uid,
					// but just in case a particular env needs it...
					session -> session.getSessionIdentifier().toString(),
					context,
					firstJdbcParameterBindingsConsumer
			);
		}
		else {
			return new TableBasedDeleteHandler(
					sqmDelete,
					domainParameterXref,
					getTemporaryTable(),
					getTemporaryTableStrategy(),
					false,
					// generally a global temp table should already track a Connection-specific uid,
					// but just in case a particular env needs it...
					session -> session.getSessionIdentifier().toString(),
					context,
					firstJdbcParameterBindingsConsumer
			);
		}
	}
}

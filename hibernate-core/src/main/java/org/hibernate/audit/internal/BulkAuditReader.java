package org.hibernate.audit.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.audit.AuditLog;
import org.hibernate.audit.ModificationType;
import org.hibernate.binder.internal.TenantIdBinder;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.internal.LoaderSelectBuilder;
import org.hibernate.loader.ast.internal.LoaderSqlAstCreationState;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.internal.BaseExecutionContext;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.spi.ListResultsConsumer;

import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.query.sqm.ComparisonOperator.EQUAL;

/// Reads the audit rows written for one hierarchy at transaction completion.
/// A tracking listener needs each identifier and modification type. For
/// `@ModifiedEntities` alone, only the distinct concrete types are needed.
public record BulkAuditReader(EntityPersister root, boolean tracking) {
	public record Change(EntityPersister entity, @Nullable Object id, @Nullable ModificationType modificationType) {
	}

	public List<Change> read(Object changesetId, SharedSessionContractImplementor session) {
		final var revision = castNonNull( root.getAuditMapping() ).getChangesetIdMapping( root.getTableName() );
		final var parameter = new SqlTypedMappingJdbcParameter( revision );
		final var statement = createSelect( revision, parameter, session );

		final var mapping = revision.getJdbcMapping();
		final var bindings = new JdbcParameterBindingsImpl( 1 );
		bindings.addBinding(
				parameter,
				new JdbcParameterBindingImpl( mapping, mapping.convertToRelationalValue( changesetId ) )
		);
		final var services = session.getJdbcServices();
		final var select = services.getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( session.getFactory(), statement ) )
				.translate( bindings, QueryOptions.NONE );
		return services.getJdbcSelectExecutor().list(
				select,
				bindings,
				new BaseExecutionContext( session ),
				this::change,
				null,
				ListResultsConsumer.UniqueSemantic.NONE
		);
	}

	private SelectStatement createSelect(
			SelectableMapping revision,
			JdbcParameter parameter,
			SharedSessionContractImplementor session
	) {
		final var influencers = new LoadQueryInfluencers( session.getFactory() );
		influencers.setTemporalIdentifier( AuditLog.ALL_CHANGESETS );
		final var statement = LoaderSelectBuilder.createSnapshotProjection(
				root,
				influencers,
				session.getLoadQueryInfluencers().getEnabledFilter( TenantIdBinder.FILTER_NAME ),
				(table, state) -> {
					final var column = new ColumnReference( table.getPrimaryTableReference(), revision );
					state.applyPredicate( new ComparisonPredicate( column, EQUAL, parameter ) );
					return projection( table, state );
				}
		);
		statement.getQuerySpec().getSelectClause().makeDistinct( !tracking );
		return statement;
	}

	private List<DomainResult<?>> projection(TableGroup table, LoaderSqlAstCreationState state) {
		final var results = new ArrayList<DomainResult<?>>( 3 );
		final var path = table.getNavigablePath();
		if ( tracking ) {
			results.add( root.getIdentifierMapping().createDomainResult(
					path.append( EntityIdentifierMapping.ID_ROLE_NAME ),
					table,
					null,
					state
			) );
			results.add( modificationType( table, state ) );
		}
		if ( root.hasSubclasses() ) {
			final var discriminator = castNonNull( root.getDiscriminatorMapping() );
			results.add( discriminator.createDomainResult(
					path.append( discriminator.getPartName() ),
					table,
					null,
					state
			) );
		}
		else if ( !tracking ) {
			// For a single type we only need to know whether any row was written.
			final var types = state.getCreationContext().getTypeConfiguration();
			final var literal = new QueryLiteral<>( 1, types.getBasicTypeForJavaType( Integer.class ) );
			results.add( literal.createDomainResult( null, state ) );
		}
		return results;
	}

	private DomainResult<?> modificationType(TableGroup table, LoaderSqlAstCreationState state) {
		final var audit = castNonNull( root.getAuditMapping() );
		final var modification = castNonNull( audit.getModificationTypeMapping( root.getTableName() ) );
		final var mapping = modification.getJdbcMapping();
		final var selection = state.getSqlExpressionResolver().resolveSqlSelection(
				new ColumnReference( table.getPrimaryTableReference(), modification ),
				mapping.getJdbcJavaType(),
				null,
				state.getCreationContext().getTypeConfiguration()
		);
		return new BasicResult<>( selection.getValuesArrayPosition(), null, mapping );
	}

	private Change change(Object[] row) {
		final var entity = root.hasSubclasses() ? concreteType( row[row.length - 1] ) : root;
		return tracking
				? new Change( entity, row[0], (ModificationType) row[1] )
				: new Change( entity, null, null );
	}

	private EntityPersister concreteType(Object type) {
		final var metamodel = root.getFactory().getMappingMetamodel();
		return type instanceof Class<?> entityClass
				? metamodel.getEntityDescriptor( entityClass )
				: metamodel.getEntityDescriptor( (String) type );
	}
}

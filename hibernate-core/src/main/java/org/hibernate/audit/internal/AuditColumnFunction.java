package org.hibernate.audit.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import jakarta.annotation.Nonnull;
import org.hibernate.audit.ModificationType;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.function.AbstractSqmFunctionDescriptor;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingSqmFunction;
import org.hibernate.query.sqm.function.SqmFunctionDescriptor;
import org.hibernate.query.sqm.produce.function.ArgumentsValidator;
import org.hibernate.query.sqm.produce.function.FunctionReturnTypeResolver;
import org.hibernate.query.sqm.produce.function.StandardArgumentsValidators;
import org.hibernate.query.sqm.produce.function.StandardFunctionReturnTypeResolvers;
import org.hibernate.query.sqm.sql.spi.SqmToSqlAstConverter;
import org.hibernate.query.sqm.tree.spi.SqmCopyContext;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.type.descriptor.java.spi.UnknownBasicJavaType;
import org.hibernate.type.descriptor.jdbc.ObjectJdbcType;
import org.hibernate.type.internal.BasicTypeImpl;
import org.hibernate.type.spi.TypeConfiguration;

import static java.util.Collections.singletonList;
import static org.hibernate.metamodel.mapping.internal.CurrentState.readsCurrentState;
import static org.hibernate.metamodel.mapping.internal.CurrentState.revisionTable;

/**
 * HQL function for accessing audit columns of temporal entities.
 * <ul>
 *   <li>{@code changesetId(e)}: returns the changeset identifier
 *   <li>{@code modificationType(e)}: returns the modification type
 * </ul>
 * These functions are only valid for
 * {@linkplain org.hibernate.annotations.Audited audited} entities
 * queried in
 * {@linkplain org.hibernate.audit.AuditLog#ALL_CHANGESETS all-changesets}
 * mode.
 *
 * @author Marco Belladelli
 * @since 7.4
 */
public class AuditColumnFunction extends AbstractSqmFunctionDescriptor {

	public static final String CHANGESET_ID_FUNCTION = "changesetId";
	public static final String MODIFICATION_TYPE_FUNCTION = "modificationType";

	private static final FunctionRenderer PASSTHROUGH_RENDERER =
			(sqlAppender, sqlAstArguments, returnType, walker)
					-> sqlAstArguments.get( 0 ).accept( walker );

	private final boolean changesetId;

	public AuditColumnFunction(String name, boolean changesetId, TypeConfiguration typeConfiguration) {
		super(
				name,
				StandardArgumentsValidators.exactly( 1 ),
				changesetId
						// changesetId: type is unknown at registration time, resolved at SQL AST conversion
						? StandardFunctionReturnTypeResolvers.invariant(
						new BasicTypeImpl<>( new UnknownBasicJavaType<>( Object.class ), ObjectJdbcType.INSTANCE )
				)
						// modificationType: proper enum type
						: StandardFunctionReturnTypeResolvers.invariant(
						typeConfiguration.standardBasicTypeForJavaType( ModificationType.class )
				),
				null
		);
		this.changesetId = changesetId;
	}

	@Override
	protected <T> SelfRenderingSqmFunction<T> generateSqmFunctionExpression(
			List<? extends SqmTypedNode<?>> arguments,
			@Nullable ReturnableType<T> impliedResultType,
			QueryEngine queryEngine) {
		return new AuditColumnSqmFunction<>(
				this,
				changesetId,
				arguments,
				impliedResultType,
				queryEngine
		);
	}

	private static class AuditColumnSqmFunction<T> extends SelfRenderingSqmFunction<T> {

		private final boolean changesetId;

		AuditColumnSqmFunction(
				@Nonnull AuditColumnFunction descriptor,
				boolean changesetId,
				@Nonnull List<? extends SqmTypedNode<?>> arguments,
				@Nullable ReturnableType<T> impliedResultType,
				@Nonnull QueryEngine queryEngine) {
			super(
					descriptor,
					PASSTHROUGH_RENDERER,
					arguments,
					impliedResultType,
					descriptor.getArgumentsValidator(),
					descriptor.getReturnTypeResolver(),
					queryEngine.getCriteriaBuilder(),
					descriptor.getName()
			);
			this.changesetId = changesetId;
		}

		private AuditColumnSqmFunction(
				@Nonnull SqmFunctionDescriptor descriptor,
				@Nonnull FunctionRenderer renderer,
				boolean changesetId,
				@Nonnull List<? extends SqmTypedNode<?>> arguments,
				@Nullable ReturnableType<T> impliedResultType,
				@Nullable ArgumentsValidator argumentsValidator,
				@Nonnull FunctionReturnTypeResolver returnTypeResolver,
				@Nonnull NodeBuilder nodeBuilder,
				@Nonnull String name) {
			super(
					descriptor, renderer, arguments, impliedResultType,
					argumentsValidator, returnTypeResolver, nodeBuilder, name
			);
			this.changesetId = changesetId;
		}

		@Nonnull
		@Override
		public AuditColumnSqmFunction<T> copy(@Nonnull SqmCopyContext context) {
			final var existing = context.getCopy( this );
			if ( existing != null ) {
				return existing;
			}
			final var arguments = new ArrayList<SqmTypedNode<?>>( getArguments().size() );
			for ( var argument : getArguments() ) {
				arguments.add( argument.copy( context ) );
			}
			return context.registerCopy(
					this,
					new AuditColumnSqmFunction<>(
							getFunctionDescriptor(),
							getFunctionRenderer(),
							changesetId,
							arguments,
							getImpliedResultType(),
							getArgumentsValidator(),
							getReturnTypeResolver(),
							nodeBuilder(),
							getFunctionName()
					)
			);
		}

		@Nonnull
		@Override
		public Expression convertToSqlAst(@Nonnull SqmToSqlAstConverter walker) {
			final var entityTableGroup = entityTableGroup( (SqmPath<?>) getArguments().get( 0 ), walker );
			if ( entityTableGroup == null
					|| !(entityTableGroup.getModelPart() instanceof EntityValuedModelPart entityPart) ) {
				throw new IllegalArgumentException( "Argument of '" + getFunctionName() + "()' is not an entity" );
			}
			final var entityMapping = entityPart.getEntityMappingType();
			final var auditMapping = entityMapping.getAuditMapping();
			if ( auditMapping == null ) {
				throw new IllegalArgumentException(
						"Entity '" + entityMapping.getEntityName()
								+ "' is not audited"
				);
			}

			// modificationType lives on the root (identifier) table, not subclass tables
			final String originalTable = changesetId
					? revisionTable( entityMapping, entityTableGroup )
					: entityMapping.getIdentifierTableDetails().getTableName();
			final var selectableMapping = changesetId
					? auditMapping.getChangesetIdMapping( originalTable )
					: auditMapping.getModificationTypeMapping( originalTable );

			final var influencers = walker.getLoadQueryInfluencers();
			if ( !auditMapping.useAuxiliaryTable( influencers )
					|| readsCurrentState( entityTableGroup, walker ) ) {
				throw new IllegalArgumentException(
						"Entity '" + entityMapping.getEntityName()
								+ "' is read as its current state here, so '" + getFunctionName()
								+ "()' has no audit row to read"
				);
			}

			final var tableReference = entityTableGroup.resolveTableReference(
					entityTableGroup.getNavigablePath(),
					originalTable
			);
			final var columnReference =
					new ColumnReference( tableReference, selectableMapping );
			return new SelfRenderingFunctionSqlAstExpression<>(
					getFunctionName(),
					getFunctionRenderer(),
					singletonList( columnReference ),
					null,
					selectableMapping.getJdbcMapping()
			);
		}

		/**
		 * The table group of the entity the path refers to, which for a
		 * collection join is the element's.
		 */
		private static @Nullable TableGroup entityTableGroup(SqmPath<?> entityPath, SqmToSqlAstConverter walker) {
			final var fromClauseAccess = walker.getFromClauseAccess();
			var tableGroup = fromClauseAccess.findTableGroup( entityPath.getNavigablePath() );
			if ( tableGroup == null ) {
				// an implicit join gets its table group when the path is visited
				entityPath.accept( walker );
				tableGroup = fromClauseAccess.findTableGroup( entityPath.getNavigablePath() );
			}
			return tableGroup instanceof PluralTableGroup pluralTableGroup
					? pluralTableGroup.getElementTableGroup()
					: tableGroup;
		}
	}
}

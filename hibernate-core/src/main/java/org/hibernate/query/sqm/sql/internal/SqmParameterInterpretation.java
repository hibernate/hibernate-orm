package org.hibernate.query.sqm.sql.internal;

import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.metamodel.mapping.DiscriminatedAssociationModelPart;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityAssociationMapping;
import org.hibernate.metamodel.mapping.EntityValuedModelPart;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.SemanticException;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.result.DomainResultProducer;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.basic.BasicResult;

/**
 * @author Steve Ebersole
 */
public class SqmParameterInterpretation implements Expression, DomainResultProducer, SqlTupleContainer {
	private final MappingModelExpressible<?> valueMapping;
	private final List<JdbcParameter> jdbcParameters;
	private final @Nonnull QueryParameter<?> queryParameter;
	private Expression resolvedExpression;

	public SqmParameterInterpretation(
			@Nonnull List<JdbcParameter> jdbcParameters,
			@Nonnull MappingModelExpressible<?> valueMapping,
			@Nonnull QueryParameter<?> queryParameter
	) {
		this.queryParameter = queryParameter;
		if ( valueMapping instanceof EntityAssociationMapping mapping ) {
			this.valueMapping = mapping.getForeignKeyDescriptor().getPart( mapping.getSideNature() );
		}
		else if ( valueMapping instanceof EntityValuedModelPart entityValuedModelPart ) {
			this.valueMapping = entityValuedModelPart.getEntityMappingType().getIdentifierMapping();
		}
		else {
			this.valueMapping = valueMapping;
		}

		assert jdbcParameters != null;
		assert !jdbcParameters.isEmpty();

		this.jdbcParameters = jdbcParameters;
	}

	public @Nonnull QueryParameter<?> getQueryParameter() {
		return queryParameter;
	}

	private Expression determineResolvedExpression(List<JdbcParameter> jdbcParameters, MappingModelExpressible<?> valueMapping) {
		if ( valueMapping instanceof EmbeddableValuedModelPart
				|| valueMapping instanceof DiscriminatedAssociationModelPart ) {
			return new SqlTuple( jdbcParameters, valueMapping );
		}

		assert jdbcParameters.size() == 1;
		return jdbcParameters.get( 0 );
	}

	public Expression getResolvedExpression() {
		// We need to defer the resolution because the JdbcParameter might be replaced in BaseSqmToSqlAstConverter#replaceJdbcParametersType
		if ( resolvedExpression == null ) {
			resolvedExpression = determineResolvedExpression( jdbcParameters, this.valueMapping );
		}
		return resolvedExpression;
	}

	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		getResolvedExpression().accept( sqlTreeWalker );
	}

	@Override
	public MappingModelExpressible<?> getExpressionType() {
		return valueMapping;
	}

	@Override
	public DomainResult<?> createDomainResult(
			String resultVariable,
			DomainResultCreationState creationState) {
		final var resolvedExpression = getResolvedExpression();
		if ( resolvedExpression instanceof SqlTuple ) {
			throw new SemanticException( "Composite query parameter cannot be used in select", (String) null );
		}

		final var jdbcMapping = resolvedExpression.getExpressionType().getSingleJdbcMapping();
		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		final var sqlSelection =
				sqlAstCreationState.getSqlExpressionResolver()
						.resolveSqlSelection(
								resolvedExpression,
								jdbcMapping.getJdbcJavaType(),
								null,
								sqlAstCreationState.getCreationContext().getTypeConfiguration()
						);
		return new BasicResult(
				sqlSelection.getValuesArrayPosition(),
				resultVariable,
				jdbcMapping.getMappedJavaType(),
				jdbcMapping.getValueConverter(),
				null,
				false,
				false
		);
	}

	@Override
	public SqlTuple getSqlTuple() {
		final var resolvedExpression = getResolvedExpression();
		return resolvedExpression instanceof SqlTuple tuple ? tuple : null;
	}

	@Override
	public void applySqlSelections(DomainResultCreationState creationState) {
		resolveSqlSelection( creationState );
	}

	public SqlSelection resolveSqlSelection(DomainResultCreationState creationState) {
		final var resolvedExpression = getResolvedExpression();
		if ( resolvedExpression instanceof SqlTuple ) {
			throw new SemanticException( "Composite query parameter cannot be used in select", (String) null );
		}

		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		return sqlAstCreationState.getSqlExpressionResolver().resolveSqlSelection(
				resolvedExpression,
				resolvedExpression.getExpressionType().getSingleJdbcMapping().getMappedJavaType(),
				null,
				sqlAstCreationState.getCreationContext().getTypeConfiguration()
		);
	}
}

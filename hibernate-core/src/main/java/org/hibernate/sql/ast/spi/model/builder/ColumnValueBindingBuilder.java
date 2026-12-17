package org.hibernate.sql.ast.spi.model.builder;

import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nullable;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.ColumnValueParameterList;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TenantIdColumnValueBinding;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.DefaultExpression;
import org.hibernate.sql.ast.spi.query.expression.ParameterizedSqlExpression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;

/**
 * Builder for {@link ColumnValueBinding} instances
 *
 * @author Steve Ebersole
 */
public final class ColumnValueBindingBuilder {

	private ColumnValueBindingBuilder() {
	}

	public static TenantIdColumnValueBinding createTenantRestriction(
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			Consumer<? super ColumnValueParameter> parameterConsumer
	) {
		return new TenantIdColumnValueBinding( createValueBinding(
				"?",
				selectableMapping,
				mutatingTableReference,
				ParameterUsage.TENANT,
				parameterConsumer
		) );
	}

	public static ColumnValueBinding createValueBinding(
			@Nullable String writeExpression,
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			ParameterUsage parameterUsage,
			Consumer<? super ColumnValueParameter> parameterConsumer
	) {
		final var column = new ColumnReference( mutatingTableReference, selectableMapping );
		if ( writeExpression == null || "null".equalsIgnoreCase( writeExpression ) ) {
			return ColumnValueBinding.nullValue( column, selectableMapping );
		}
		final var jdbcMapping = selectableMapping.getJdbcMapping();
		if ( "default".equalsIgnoreCase( writeExpression ) ) {
			return new ColumnValueBinding( column, selectableMapping, new DefaultExpression( jdbcMapping ) );
		}
		final boolean plainParameter = "?".equals( writeExpression );
		if ( !plainParameter && ParameterizedSqlExpression.indexOfParameter( writeExpression, 0 ) < 0 ) {
			return new ColumnValueBinding(
					column,
					selectableMapping,
					new SelfRenderingSqlFragmentExpression( writeExpression, jdbcMapping )
			);
		}

		final var jdbcType = jdbcMapping.getJdbcType();
		final var aggregate = jdbcType instanceof AggregateJdbcType aggregateJdbcType
				? aggregateJdbcType.getEmbeddableMappingType()
				: null;
		if ( aggregate != null && plainParameter && aggregate.getAggregateWriteExpression() != null ) {
			writeExpression = aggregate.getAggregateWriteExpression();
		}
		if ( aggregate != null && !aggregate.shouldBindAggregateMapping() ) {
			final var parameters = new ColumnValueParameterList(
					mutatingTableReference,
					parameterUsage,
					aggregate.getJdbcTypeCount()
			);
			aggregate.forEachSelectable( parameters );
			parameters.forEach( parameterConsumer );
			return new ColumnValueBinding(
					column,
					selectableMapping,
					new ParameterizedSqlExpression( writeExpression, parameters, jdbcMapping ),
					parameters
			);
		}

		final var parameter = new ColumnValueParameter( column, parameterUsage, selectableMapping );
		parameterConsumer.accept( parameter );
		if ( "?".equals( writeExpression ) ) {
			final var binding = new ColumnValueBinding( column, selectableMapping, parameter );
			return parameterUsage == ParameterUsage.SET ? binding.forAssignment() : binding;
		}
		final var parameters = List.of( parameter );
		return new ColumnValueBinding(
				column,
				selectableMapping,
				new ParameterizedSqlExpression( writeExpression, parameters, jdbcMapping ),
				parameters
		);
	}

	/// All additional bindings share the parameter of the value being written.
	public static void addAdditionalBindings(
			ColumnValueBinding binding,
			MutatingTableReference mutatingTableReference,
			Consumer<ColumnValueBinding> consumer
	) {
		final var transformer = binding.getColumnReference().getValueTransformer();
		final var parameters = binding.getParameters();
		if ( transformer != null && parameters.size() == 1 ) {
			final var parameter = parameters.get( 0 );
			if ( parameter.getUsage() == ParameterUsage.SET ) {
				for ( var additional : transformer.getAdditionalWrites() ) {
					final var mapping = additional.getColumn();
					consumer.accept( new ColumnValueBinding(
							new ColumnReference( mutatingTableReference, mapping ),
							mapping,
							additional.write( parameter ),
							parameters,
							binding.isAttributeInsertable()
					) );
				}
			}
		}
	}
}

package org.hibernate.sql.ast.spi.model.builder;

import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nullable;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.spi.OpaqueColumnValueTransformer;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.ColumnValueParameterList;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TenantIdColumnValueBinding;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.DefaultExpression;
import org.hibernate.sql.ast.spi.query.expression.Expression;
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
		final List<ColumnValueParameter> parameters;
		if ( aggregate != null && !aggregate.shouldBindAggregateMapping() ) {
			final var components = new ColumnValueParameterList(
					mutatingTableReference,
					parameterUsage,
					aggregate.getJdbcTypeCount()
			);
			aggregate.forEachSelectable( components );
			parameters = components;
		}
		else {
			parameters = List.of( new ColumnValueParameter( column, parameterUsage, selectableMapping ) );
		}
		parameters.forEach( parameterConsumer );

		final Expression value;
		if ( !plainParameter ) {
			value = new ParameterizedSqlExpression( writeExpression, parameters, jdbcMapping );
		}
		else if ( aggregate != null ) {
			value = aggregate.createAggregateWriteExpression( parameters );
		}
		else {
			value = parameters.get( 0 );
		}
		final var binding = new ColumnValueBinding( column, selectableMapping, value, parameters );
		return plainParameter && parameterUsage == ParameterUsage.SET ? binding.forAssignment() : binding;
	}

	/// All additional bindings share the parameter of the value being written.
	public static void addAdditionalBindings(
			ColumnValueBinding binding,
			MutatingTableReference mutatingTableReference,
			Consumer<ColumnValueBinding> consumer
	) {
		if ( binding.getColumnReference().getValueTransformer() instanceof OpaqueColumnValueTransformer transformer ) {
			final var parameters = binding.getParameters();
			if ( parameters.size() == 1 && parameters.get( 0 ).getUsage() == ParameterUsage.SET ) {
				for ( var additional : transformer.getAdditionalWrites() ) {
					final var mapping = additional.getColumn();
					consumer.accept( new ColumnValueBinding(
							new ColumnReference( mutatingTableReference, mapping ),
							mapping,
							additional.write( parameters.get( 0 ) ),
							parameters,
							binding.isAttributeInsertable()
					) );
				}
			}
		}
	}
}

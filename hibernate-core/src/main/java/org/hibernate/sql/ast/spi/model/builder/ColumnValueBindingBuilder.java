package org.hibernate.sql.ast.spi.model.builder;

import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingImpl;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.ColumnValueParameterList;
import org.hibernate.sql.ast.spi.model.ColumnWriteFragment;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.TenantIdColumnValueBinding;
import org.hibernate.type.descriptor.jdbc.AggregateJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

/**
 * Builder for {@link ColumnValueBinding} instances
 *
 * @author Steve Ebersole
 */
public final class ColumnValueBindingBuilder {

	/**
	 * rexgex used to split the write-expressions into chunks of (1) quoted strings and (2) everything else.
	 */
	private static final String SPLIT_REGEX = "[^\\s\"']+|\"([^\"]*)\"|'([^']*)'";
	private static final Pattern SPLIT_PATTERN = Pattern.compile( SPLIT_REGEX );

	private ColumnValueBindingBuilder() {
	}

	public static TenantIdColumnValueBinding createTenantRestriction(
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			Consumer<Object> parameterConsumer) {
		return new TenantIdColumnValueBinding( createValueBinding(
				"?", selectableMapping, mutatingTableReference, ParameterUsage.TENANT, parameterConsumer ) );
	}

	public static ColumnValueBinding createValueBinding(
			@Nullable String writeExpression,
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			ParameterUsage parameterUsage,
			Consumer<Object> parameterConsumer) {
		final ColumnReference columnReference = new ColumnReference( mutatingTableReference, selectableMapping );
		final ColumnWriteFragment columnWriteFragment = buildWriteFragment(
				writeExpression,
				selectableMapping,
				mutatingTableReference,
				columnReference,
				parameterUsage,
				parameterConsumer
		);
		return new ColumnValueBinding( columnReference, columnWriteFragment ) ;
	}

	/// All index bindings share the parameter of the value being written.
	public static void addIndexBindings(
			ColumnValueBinding binding,
			MutatingTableReference mutatingTableReference,
			Consumer<ColumnValueBinding> consumer
	) {
		final var transformer = binding.getColumnReference().getValueTransformer();
		final var write = binding.getValueExpression();
		if ( transformer != null && write != null && write.getParameters().size() == 1 ) {
			final var parameter = write.getParameters().iterator().next();
			if ( parameter.getUsage() == ParameterUsage.SET ) {
				for ( var index : transformer.getWriteIndexes() ) {
					consumer.accept( createIndexBinding( binding, mutatingTableReference, index, parameter ) );
				}
			}
		}
	}

	private static ColumnValueBinding createIndexBinding(
			ColumnValueBinding binding,
			MutatingTableReference mutatingTableReference,
			ColumnValueTransformer.Index index,
			ColumnValueParameter parameter
	) {
		final var indexMapping = new SelectableMappingImpl(
				mutatingTableReference.getTableName(),
				index.getColumnName(),
				null,
				null,
				null,
				32L,
				null,
				null,
				null,
				false,
				true,
				binding.isAttributeInsertable(),
				binding.isAttributeUpdatable(),
				false,
				false,
				index.getJdbcMapping()
		);
		return new ColumnValueBinding(
				new ColumnReference( mutatingTableReference, indexMapping ),
				new ColumnWriteFragment( List.of( parameter ), indexMapping, index.of( parameter ) ),
				binding.isAttributeInsertable()
		);
	}

	public static ColumnWriteFragment buildWriteFragment(
			@Nullable String writeExpression,
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			ColumnReference columnReference,
			ParameterUsage parameterUsage,
			Consumer<Object> parameterConsumer) {
		if ( writeExpression == null ) {
			return null;
		}

		if ( writeExpression.equals( "?" )
				|| ( writeExpression.contains( "?" ) && !writeExpression.contains( "'" ) ) ) {
			return buildParameterizedWriteFragment( writeExpression, selectableMapping, mutatingTableReference, columnReference, parameterUsage, parameterConsumer );
		}

		if ( !writeExpression.contains( "?" ) ) {
			return new ColumnWriteFragment( writeExpression, selectableMapping );
		}

		if ( containsParameter( writeExpression ) ) {
			return buildParameterizedWriteFragment( writeExpression, selectableMapping, mutatingTableReference, columnReference, parameterUsage, parameterConsumer );
		}

		return new ColumnWriteFragment( writeExpression, selectableMapping );
	}

	private static ColumnWriteFragment buildParameterizedWriteFragment(
			String writeExpression,
			SelectableMapping selectableMapping,
			MutatingTableReference mutatingTableReference,
			ColumnReference columnReference,
			ParameterUsage parameterUsage,
			Consumer<Object> parameterConsumer) {
		final JdbcType jdbcType = selectableMapping.getJdbcMapping().getJdbcType();
		final var valueTransformer = selectableMapping.getValueTransformer();
		if ( valueTransformer != null && parameterUsage == ParameterUsage.SET ) {
			final var parameter = new ColumnValueParameter( columnReference, parameterUsage );
			parameterConsumer.accept( parameter );
			return new ColumnWriteFragment( List.of( parameter ), selectableMapping,
					valueTransformer.write( parameter ) );
		}
		final EmbeddableMappingType aggregateMappingType =
				jdbcType instanceof AggregateJdbcType aggregateJdbcType
						? aggregateJdbcType.getEmbeddableMappingType()
						: null;
		if ( aggregateMappingType != null && !aggregateMappingType.shouldBindAggregateMapping() ) {
			final ColumnValueParameterList parameters = new ColumnValueParameterList(
					mutatingTableReference,
					parameterUsage,
					aggregateMappingType.getJdbcTypeCount()
			);
			aggregateMappingType.forEachSelectable( parameters );
			parameterConsumer.accept( parameters );

			return new ColumnWriteFragment( writeExpression, parameters, selectableMapping );
		}
		else {
			final ColumnValueParameter parameter = new ColumnValueParameter( columnReference, parameterUsage );
			parameterConsumer.accept( parameter );
			return new ColumnWriteFragment( writeExpression, parameter, selectableMapping );
		}
	}

	private static boolean containsParameter(String writeExpression) {
		final Matcher matcher = SPLIT_PATTERN.matcher( writeExpression );
		while ( matcher.find() ) {
			final String group = matcher.group();
			if ( group.startsWith( "'" ) && group.endsWith( "'" ) ) {
				continue;
			}

			if ( group.contains( "?" ) ) {
				return true;
			}
		}

		return false;
	}
}

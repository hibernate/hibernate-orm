package org.hibernate.sql.exec.internal;

import jakarta.annotation.Nonnull;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nullable;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.spi.IndexedConsumer;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.MappingType;
import org.hibernate.metamodel.mapping.SqlExpressible;
import org.hibernate.sql.ast.spi.SqlAstWalker;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.type.BasicType;
import org.hibernate.type.internal.SharedGenericBasicType;
import org.hibernate.type.descriptor.java.EnumJavaType;

/**
 * @author Steve Ebersole
 */
public abstract class AbstractJdbcParameter
		implements JdbcParameter, JdbcParameterBinder, MappingModelExpressible, SqlExpressible, BasicValuedMapping {

	private final JdbcMapping jdbcMapping;
	private final @Nullable Integer parameterId;

	public AbstractJdbcParameter(JdbcMapping jdbcMapping) {
		this( jdbcMapping, null );
	}

	public AbstractJdbcParameter(JdbcMapping jdbcMapping, @Nullable Integer parameterId) {
		this.jdbcMapping = jdbcMapping;
		this.parameterId = parameterId;
	}

	@Override
	public JdbcParameterBinder getParameterBinder() {
		return this;
	}

	@Nonnull
	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	@Nonnull
	@Override
	public MappingType getMappedType() {
		return jdbcMapping;
	}

	@Override
	public @Nullable Integer getParameterId() {
		return parameterId;
	}

	@Override
	public void accept(SqlAstWalker sqlTreeWalker) {
		sqlTreeWalker.visitParameter( this );
	}

	@Nonnull
	@Override
	public JdbcMapping getSingleJdbcMapping() {
		return jdbcMapping;
	}


	@Override
	public void bindParameterValue(
			PreparedStatement statement,
			int startPosition,
			JdbcParameterBindings jdbcParamBindings,
			ExecutionContext executionContext) throws SQLException {
		final var binding = jdbcParamBindings.getBinding( AbstractJdbcParameter.this );
		if ( binding == null ) {
			throw new ExecutionException( "JDBC parameter value not bound - " + this );
		}

		final var jdbcMapping = jdbcMapping( executionContext, binding );
		bindParameterValue( jdbcMapping, statement, binding.getBindValue(), startPosition, executionContext );
	}

	/// Creates a binder for this parameter which resolves the value like
	/// [#bindParameterValue(PreparedStatement, int, JdbcParameterBindings, ExecutionContext)],
	/// but passes the given context to the [org.hibernate.type.descriptor.ValueBinder].
	/// A subclass which does not customize the binding may return this from
	/// [#withParameterContext(ParameterContext)].
	///
	/// @since 8.0
	protected final JdbcParameterBinder createContextualBinder(ParameterContext context) {
		return context == ParameterContext.OTHER ? this : new ContextualBinder( this, context );
	}

	/// Returns the parameter for which the given binder binds the value, if the binder is a parameter itself
	/// or was created by [#createContextualBinder(ParameterContext)].
	///
	/// @throws ClassCastException if the binder is something else
	/// @since 8.0
	public static JdbcParameter asJdbcParameter(JdbcParameterBinder binder) {
		return binder instanceof ContextualBinder contextualBinder
				? contextualBinder.parameter()
				: (JdbcParameter) binder;
	}

	private record ContextualBinder(AbstractJdbcParameter parameter, ParameterContext context)
			implements JdbcParameterBinder {
		@Override
		public void bindParameterValue(
				PreparedStatement statement,
				int startPosition,
				JdbcParameterBindings jdbcParamBindings,
				ExecutionContext executionContext) throws SQLException {
			final var binding = jdbcParamBindings.getBinding( parameter );
			if ( binding == null ) {
				throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
			}

			//noinspection unchecked
			parameter.jdbcMapping( executionContext, binding ).getJdbcValueBinder()
					.bind( statement, binding.getBindValue(), startPosition, executionContext.getSession(), context );
		}

		@Override
		public JdbcParameterBinder withParameterContext(ParameterContext context) {
			return context == this.context ? this : parameter.createContextualBinder( context );
		}
	}

	private JdbcMapping jdbcMapping(ExecutionContext executionContext, JdbcParameterBinding binding) {
		JdbcMapping jdbcMapping = binding.getBindType();

		if ( jdbcMapping == null ) {
			jdbcMapping = this.jdbcMapping;
		}

		// A shared generic Object view already has proven JDBC endpoints. Only
		// parameters without a known mapping infer storage from the bind value.
		if ( jdbcMapping == null || jdbcMapping.getMappedJavaType().getJavaTypeClass() == Object.class
				&& !( jdbcMapping instanceof SharedGenericBasicType<?> ) ) {
			jdbcMapping = guessBindType( executionContext, binding.getBindValue(), jdbcMapping );
		}

		if ( jdbcMapping == null ) {
			throw new ExecutionException( "No JDBC mapping could be inferred for parameter - " + this );
		}

		return jdbcMapping;
	}

	protected void bindParameterValue(
			JdbcMapping jdbcMapping,
			PreparedStatement statement,
			Object bindValue,
			int startPosition,
			ExecutionContext executionContext)
					throws SQLException {
		//noinspection unchecked
		jdbcMapping.getJdbcValueBinder()
				.bind( statement, bindValue, startPosition, executionContext.getSession() );
	}

	private JdbcMapping guessBindType(ExecutionContext executionContext, Object bindValue, JdbcMapping jdbcMapping) {
		if ( bindValue == null && jdbcMapping != null ) {
			return jdbcMapping;
		}
		else {
			final var parameterType =
					executionContext.getSession().getFactory().getMappingMetamodel()
							.resolveParameterBindType( bindValue );
			return parameterType == null && bindValue instanceof Enum<?> enumValue
					? createEnumType( executionContext, enumValue.getDeclaringClass() )
					: parameterType instanceof JdbcMapping ? (JdbcMapping) parameterType : null;
		}
	}

	private static <E extends Enum<E>> BasicType<E> createEnumType(ExecutionContext executionContext, Class<E> enumClass) {
		final var enumJavaType = new EnumJavaType<>( enumClass );
		final var typeConfiguration = executionContext.getSession().getTypeConfiguration();
		final var indicators = typeConfiguration.getCurrentBaseSqlTypeIndicators();
		final var jdbcType =
				// we don't know whether to map the enum as ORDINAL or STRING,
				// so just accept the default from the TypeConfiguration, which
				// is usually ORDINAL (the default according to JPA)
				enumJavaType.getRecommendedJdbcType( indicators );
		return typeConfiguration.getBasicTypeRegistry().resolve( enumJavaType, jdbcType );
	}

	@Nonnull
	@Override
	public MappingModelExpressible<?> getExpressionType() {
		return this;
	}

	@Override
	public int getJdbcTypeCount() {
		return 1;
	}

	@Override
	public int forEachJdbcType(int offset, @Nonnull IndexedConsumer<JdbcMapping> action) {
		action.accept( offset, jdbcMapping );
		return getJdbcTypeCount();
	}

	@Nullable
	@Override
	public Object disassemble(@Nullable Object value, @Nullable SharedSessionContractImplementor session) {
		return BasicValuedMapping.super.disassemble( value, session );
	}

	@Override
	public void addToCacheKey(@Nonnull MutableCacheKeyBuilder cacheKey, @Nullable Object value, @Nullable SharedSessionContractImplementor session) {
		BasicValuedMapping.super.addToCacheKey( cacheKey, value, session );
	}

	@Override
	public <X, Y> int forEachDisassembledJdbcValue(
			@Nullable Object value,
			int offset,
			@Nullable X x,
			@Nullable Y y,
			@Nonnull JdbcValuesBiConsumer<X, Y> valuesConsumer,
			@Nullable SharedSessionContractImplementor session) {
		valuesConsumer.consume( offset, x, y, value, jdbcMapping );
		return getJdbcTypeCount();
	}
}

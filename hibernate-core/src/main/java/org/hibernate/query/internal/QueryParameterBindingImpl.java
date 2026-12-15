package org.hibernate.query.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.BasicValuedMapping;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.ModelPart;
import org.hibernate.query.QueryArgumentException;
import org.hibernate.type.BindableType;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindingTypeResolver;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.type.NullType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.type.internal.SharedGenericBasicType;

import jakarta.persistence.TemporalType;

import static org.hibernate.engine.internal.CacheHelper.addBasicValueToCacheKey;
import static org.hibernate.type.descriptor.java.JavaTypeHelper.isTemporal;
import static org.hibernate.type.internal.BindingTypeHelper.resolveTemporalPrecision;

/**
 * The standard implementation of {@link QueryParameterBinding}.
 *
 * @author Steve Ebersole
 */
public class QueryParameterBindingImpl<T> implements QueryParameterBinding<T> {
	private final QueryParameter<T> queryParameter;
	private final SessionFactoryImplementor sessionFactory;

	private boolean isBound;
	private boolean isMultiValued;

	private @Nullable BindableType<T> bindType;
	private @Nullable BindableType<T> declaredBindType;
	private boolean sharedGenericContext;
	private @Nullable MappingModelExpressible<T> type;
	private @Nullable @SuppressWarnings("deprecation") TemporalType explicitTemporalPrecision;

	private T bindValue;
	private Collection<? extends T> bindValues;
	private Object uncoercedBindValue;
	private transient @Nullable List<JdbcParameterBinding> sharedGenericCacheBindings;
	private Collection<?> uncoercedBindValues;

	/**
	 * Used by {@link org.hibernate.procedure.ProcedureCall}
	 */
	protected QueryParameterBindingImpl(
			QueryParameter<T> queryParameter,
			SessionFactoryImplementor sessionFactory) {
		this( queryParameter, sessionFactory, queryParameter.getHibernateType() );
	}

	/**
	 * Used by Query (SQM) and NativeQuery
	 */
	public QueryParameterBindingImpl(
			QueryParameter<T> queryParameter,
			SessionFactoryImplementor sessionFactory,
			@Nullable BindableType<T> bindType) {
		this.queryParameter = queryParameter;
		this.sessionFactory = sessionFactory;
		this.bindType = bindType;
		this.declaredBindType = bindType;
	}

	private QueryParameterBindingTypeResolver getParameterBindingTypeResolver() {
		return sessionFactory.getMappingMetamodel();
	}

	public TypeConfiguration getTypeConfiguration() {
		return sessionFactory.getTypeConfiguration();
	}

	@Override
	public @Nullable BindableType<T> getBindType() {
		return bindType;
	}

	@Override
	public @Nullable @SuppressWarnings("deprecation") TemporalType getExplicitTemporalPrecision() {
		return explicitTemporalPrecision;
	}

	@Override
	public boolean isBound() {
		return isBound;
	}

	@Override
	public boolean isMultiValued() {
		return isMultiValued;
	}

	@Override
	public QueryParameter<T> getQueryParameter() {
		return queryParameter;
	}

	private NodeBuilder getCriteriaBuilder() {
		return sessionFactory.getQueryEngine().getCriteriaBuilder();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// single-valued binding support

	@Override
	public T getBindValue() {
		if ( isMultiValued ) {
			throw new IllegalStateException( "Binding is multi-valued; illegal call to #getBindValue" );
		}
		return bindValue;
	}

	@Override
	public void setBindValue(Object value, boolean resolveJdbcTypeIfNecessary) {
		if ( handleAsMultiValue( value, bindType ) ) {
			setBindValues( (Collection<?>) value );
		}
		else {
			final Object coerced = coerce( value );
			validate( coerced );
			if ( value == null ) {
				// needed when setting a null value to the parameter of a native SQL query
				// TODO: this does not look like a very disciplined way to handle this
				bindNull( resolveJdbcTypeIfNecessary );
			}
			else {
				initBindType( value );
				bindSingleValue( coerced, value );
			}
		}
	}

	@Override
	public void setBindValue(
			Object value,
			@SuppressWarnings("deprecation")
			TemporalType temporalTypePrecision) {
		if ( handleAsMultiValue( value, bindType ) ) {
			setBindValues( (Collection<?>) value, temporalTypePrecision );
		}
		else {
			setExplicitTemporalPrecision( temporalTypePrecision );
			final Object coerced = coerce( value );
			validate( coerced );
			initBindType( value );
			bindSingleValue( coerced, value );
		}
	}

	@Override
	public <A> void setBindValue(A value, @Nullable BindableType<A> clarifiedType) {
		// don't coerce, because value is already of the clarified type
		validate( value );
		clarifyType( value, clarifiedType );
		bindSingleValue( value, value );
	}

	private void initBindType(Object value) {
		if ( bindType == null || bindType instanceof NullType ) {
			if ( sharedGenericContext && declaredBindType != null ) {
				bindType = declaredBindType;
				return;
			}
			@SuppressWarnings("unchecked")
			// If there is no bindType set, then this is effectively a
			// parameter of the top type. At least arguably safe cast.
			final var self = (QueryParameterBindingImpl<Object>) this;
			//noinspection UnnecessaryLocalVariable (needed to make javac happy)
			final var valueType =
					getParameterBindingTypeResolver()
							.resolveParameterBindType( value );
			self.bindType = valueType;
		}
	}

	private void bindNull(boolean resolveJdbcTypeIfNecessary) {
		sharedGenericCacheBindings = null;
		isBound = true;
		isMultiValued = false;
		bindValue = null;
		bindValues = null;
		uncoercedBindValue = null;
		uncoercedBindValues = null;
		if ( resolveJdbcTypeIfNecessary && bindType == null ) {
			final var nullType =
					getTypeConfiguration().getBasicTypeRegistry()
							.getRegisteredType( "null" );
			//noinspection unchecked
			bindType = (BindableType<T>) nullType;
		}
	}

	private boolean handleAsMultiValue(Object value, @Nullable BindableType<?> bindableType) {
		return queryParameter.allowsMultiValuedBinding()
			&& value instanceof Collection
			&& !validInstance( value, bindableType );
	}

	private void bindSingleValue(Object value, Object uncoerced) {
		sharedGenericCacheBindings = null;
		bindValue = cast( value );
		bindValues = null;
		uncoercedBindValue = uncoerced;
		uncoercedBindValues = null;
		isMultiValued = false;
		isBound = true;
	}

	private boolean validInstance(Object value, @Nullable BindableType<?> bindableType) {
		return bindableType == null
				? isRegisteredAsBasicType( value.getClass() )
				: bindableType.getJavaType().isInstance( value );
	}

	private boolean isRegisteredAsBasicType(Class<?> valueClass) {
		return getTypeConfiguration().getBasicTypeForJavaType( valueClass ) != null;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// multi-valued binding support

	@Override
	public Collection<? extends T> getBindValues() {
		if ( !isMultiValued ) {
			throw new IllegalStateException( "Binding is not multi-valued; illegal call to #getBindValues" );
		}
		return bindValues;
	}

	@Override
	public void setBindValues(Collection<?> values) {
		assertMultivalued();
		final var coerced = values.stream().map( this::coerce ).toList();
		coerced.forEach( this::validate );
		initBindType( firstNonNull( values ) );
		bindMultipleValues( coerced, values );
	}

	@Override
	public void setBindValues(
			Collection<?> values,
			@SuppressWarnings("deprecation") TemporalType temporalTypePrecision) {
		setExplicitTemporalPrecision( temporalTypePrecision );
		setBindValues( values );
	}

	@Override
	public <V> void setBindValues(Collection<? extends V> values, BindableType<V> clarifiedType) {
		assertMultivalued();
		// don't coerce, because value is already of the clarified type
		values.forEach( this::validate );
		clarifyType( values, clarifiedType );
		bindMultipleValues( values, values );
	}

	private void bindMultipleValues(Collection<?> coerced, Collection<?> uncoerced) {
		sharedGenericCacheBindings = null;
		final List<T> list = new ArrayList<>();
		final var originals = uncoerced.iterator();
		boolean unchanged = true;
		for ( var value : coerced ) {
			final var castValue = cast( value );
			list.add( castValue );
			unchanged &= originals.next() == castValue;
		}
		bindValues = list;
		bindValue = null;
		uncoercedBindValues = unchanged ? list : new ArrayList<>( uncoerced );
		uncoercedBindValue = null;
		isMultiValued = true;
		isBound = true;
	}

	private void assertMultivalued() {
		if ( !queryParameter.allowsMultiValuedBinding() ) {
			throw new IllegalArgumentException(
					"Illegal attempt to bind a collection value to a single-valued parameter"
			);
		}
	}

	private void setExplicitTemporalPrecision(@SuppressWarnings("deprecation") TemporalType precision) {
		explicitTemporalPrecision = precision;
		if ( bindType == null || isTemporal( determineJavaType( bindType ) ) ) {
			bindType = resolveTemporalPrecision( precision, bindType, getCriteriaBuilder() );
		}
	}

	private JavaType<T> determineJavaType(BindableType<T> bindType) {
		return getCriteriaBuilder().resolveExpressible( bindType ).getExpressibleJavaType();
	}

	@Override
	public @Nullable MappingModelExpressible<T> getType() {
		return type;
	}

	@Override @SuppressWarnings("unchecked")
	public boolean setType(@Nullable MappingModelExpressible<T> type) {
		if ( type instanceof BasicValuedMapping basic && basic.getJdbcMapping() instanceof SharedGenericBasicType<?> generic ) {
			validateGenericBinding( this, generic );
		}
		final MappingModelExpressible<T> previousType = this.type;
		this.type = type;
		// If the bind type is undetermined or the given type is a model part, then we try to apply a new bind type
		if ( bindType == null || bindType.getJavaType() == Object.class || type instanceof ModelPart ) {
			if ( type instanceof BindableType<?> ) {
				final boolean changed = bindType != null && type != bindType;
				bindType = (BindableType<T>) type;
				return changed;
			}
			else if ( type instanceof BasicValuedMapping basicValuedMapping ) {
				final var jdbcMapping = basicValuedMapping.getJdbcMapping();
				if ( jdbcMapping instanceof BindableType<?> ) {
					final boolean changed = bindType != null && jdbcMapping != bindType;
					if ( changed && previousType instanceof BasicValuedMapping previousBasicValuedMapping
						&& !areTypesCompatible( basicValuedMapping, previousBasicValuedMapping ) ) {
						// An SQM parameter is used in multiple type-incompatible contexts,
						// so let's play safe and not force a type onto the binding,
						// but let SQM type inference dictate the type instead
						this.type = NullType.INSTANCE;
						this.bindType = (BindableType<T>) NullType.INSTANCE;
						return true;
					}
					else {
						this.bindType = (BindableType<T>) jdbcMapping;
						return changed;
					}
				}
			}
		}
		return false;
	}

	@Internal
	public static void captureSharedGenericCacheBindings(
			QueryParameterBinding<?> binding,
			List<JdbcParameterBinding> occurrences
	) {
		if ( binding instanceof QueryParameterBindingImpl<?> standard ) {
			standard.sharedGenericCacheBindings = occurrences.isEmpty() ? null : List.copyOf( occurrences );
		}
	}

	@SuppressWarnings("unchecked")
	boolean addSharedGenericCacheKey(MutableCacheKeyBuilder key, SharedSessionContractImplementor session) {
		if ( sharedGenericCacheBindings == null ) {
			return false;
		}
		for ( var occurrence : sharedGenericCacheBindings ) {
			final var relationalType = (JavaType<Object>) occurrence.getBindType().getJdbcJavaType();
			addBasicValueToCacheKey( key, occurrence.getBindValue(), relationalType, session );
		}
		return true;
	}

	@Internal
	public static Object getOriginalBindValue(QueryParameterBinding<?> binding) {
		return binding instanceof QueryParameterBindingImpl<?> standard
				? standard.uncoercedBindValue : binding.getBindValue();
	}

	@Internal
	public static Collection<?> getOriginalBindValues(QueryParameterBinding<?> binding) {
		return binding instanceof QueryParameterBindingImpl<?> standard
				? standard.uncoercedBindValues : binding.getBindValues();
	}

	@Internal
	public static void validateGenericBinding(QueryParameterBinding<?> binding, SharedGenericBasicType<?> generic) {
		if ( binding instanceof QueryParameterBindingImpl<?> standard ) {
			standard.sharedGenericContext = true;
		}
		if ( !binding.isBound() ) {
			return;
		}
		if ( binding.isMultiValued() ) {
			final var originals = binding instanceof QueryParameterBindingImpl<?> standard
					? standard.uncoercedBindValues : binding.getBindValues();
			originals.forEach( value -> validateGenericValue( generic, value ) );
			binding.getBindValues().forEach( value -> validateGenericValue( generic, value ) );
		}
		else {
			final var original = binding instanceof QueryParameterBindingImpl<?> standard
					? standard.uncoercedBindValue : binding.getBindValue();
			validateGenericValue( generic, original );
			validateGenericValue( generic, binding.getBindValue() );
		}
	}

	private static void validateGenericValue(SharedGenericBasicType<?> generic, Object value) {
		if ( !generic.acceptsDomainValue( value ) ) {
			throw new QueryArgumentException(
					"Argument for '" + generic.getName() + "' has an incompatible Java type",
					generic.expectedJavaType( value ),
					value
			);
		}
	}

	private boolean areTypesCompatible(BasicValuedMapping mapping1, BasicValuedMapping mapping2) {
		final JdbcMapping jdbcMapping1 = mapping1.getSingleJdbcMapping();
		final JdbcMapping jdbcMapping2 = mapping2.getSingleJdbcMapping();
		// We can assume the java types are compatible, since this is relevant for cases when using the same parameter
		// in multiple contexts e.g. assignment or comparison.
		return jdbcMapping1.getJdbcType() == jdbcMapping2.getJdbcType()
				&& jdbcMapping1.getValueConverter() == jdbcMapping2.getValueConverter();
	}

	private <V> void clarifyType(Object valueOrValues, BindableType<V> clarifiedType) {
		if ( clarifiedType != null ) {
			checkClarifiedType( clarifiedType, valueOrValues );
			@SuppressWarnings("unchecked") // safe
			final var newType = (BindableType<T>) clarifiedType;
			bindType = newType;
			declaredBindType = newType;
		}
	}

	private <A> void checkClarifiedType(
			@Nonnull BindableType<A> clarifiedType,
			Object valueOrValues) {
		// For a collection parameter, the binding type is the element type.
		final var hibernateType = queryParameter.getHibernateType();
		final var parameterType = hibernateType == null
				? QueryParameterBindingParameter.getParameterTypeIfKnown( queryParameter )
				: hibernateType.getJavaType();
		if ( parameterType != null ) {
			final var clarifiedJavaType = clarifiedType.getJavaType();
			if ( !parameterType.isAssignableFrom( clarifiedJavaType ) ) {
				throw new QueryArgumentException(
						"Given type is incompatible with parameter type",
						parameterType, clarifiedJavaType, valueOrValues
				);
			}
		}
		else {
			assert queryParameter.getHibernateType() == null;
		}
	}

	private T cast(Object value) {
		if ( value == null ) {
			return null;
		}
		else {
			final var valueType = valueBindingType();
			final var bindableType =
					getCriteriaBuilder()
							.resolveExpressible( valueType );
			if ( bindableType != null ) {
				return QueryArguments.cast( value,
						bindableType.getExpressibleJavaType() );
			}
			else if ( valueType != null ) {
				return valueType.getJavaType().cast( value );
			}
			else {
				// no typing information, but in this
				// case we can view this as T = Object
				// noinspection unchecked
				return (T) value;
			}
		}
	}

	private void validate(Object value) {
		QueryParameterBindingValidator.validate( queryParameter, valueBindingType(), value, sessionFactory );
	}

	private @Nullable BindableType<T> valueBindingType() {
		// Inferred SQL contexts must not erase an explicitly declared Java type.
		return sharedGenericContext && declaredBindType != null && explicitTemporalPrecision == null
				? declaredBindType : bindType;
	}

	private Object coerce(Object value) {
		final var parameterType = valueBindingType();
		try {
			return parameterType == null ? value : coerce( value, parameterType );
		}
		catch (HibernateException ex) {
			throw new QueryArgumentException( "Argument to query parameter has an incompatible type: " + ex.getMessage(),
					parameterType.getJavaType(), value );
		}
	}

	private Object coerce(Object value, BindableType<T> parameterType) {
		if ( value == null ) {
			return null;
		}
		final var expressible = getCriteriaBuilder().resolveExpressible( parameterType );
		if ( expressible.getSqmType() instanceof SharedGenericBasicType<?> genericType ) {
			validateGenericValue( genericType, value );
			return value;
		}
		return expressible.getExpressibleJavaType().coerce( value );
	}

	private static <T> @Nullable T firstNonNull(Collection<? extends T> values) {
		final var iterator = values.iterator();
		T value = null;
		while ( value == null && iterator.hasNext() ) {
			value = iterator.next();
		}
		return value;
	}

}

package org.hibernate.query.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BiConsumer;

import jakarta.annotation.Nullable;

import org.hibernate.QueryParameterException;
import org.hibernate.bytecode.enhance.spi.interceptor.EnhancementAsProxyLazinessInterceptor;
import org.hibernate.audit.AuditLog;
import org.hibernate.cache.MutableCacheKeyBuilder;
import org.hibernate.cache.spi.QueryKey;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.internal.FilterImpl;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.QueryParameter;
import org.hibernate.query.spi.ParameterMetadataImplementor;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.spi.QueryParameterBindings;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.type.descriptor.java.JavaTypedExpressible;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.engine.internal.CacheHelper.addBasicValueToCacheKey;
import static org.hibernate.engine.internal.ManagedTypeHelper.asPersistentAttributeInterceptable;
import static org.hibernate.engine.internal.ManagedTypeHelper.isHibernateProxy;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptable;
import static org.hibernate.internal.util.collections.CollectionHelper.linkedMapOfSize;
import static org.hibernate.internal.util.collections.CollectionHelper.mapOfSize;

/**
 * Manages the group of QueryParameterBinding for a particular query.
 *
 * @author Steve Ebersole
 * @author Chris Cranford
 */
public class QueryParameterBindingsImpl implements QueryParameterBindings {
	public static final QueryParameterBindings EMPTY = from( ParameterMetadataImpl.EMPTY, null );

	private final ParameterMetadataImplementor parameterMetadata;

	private final LinkedHashMap<QueryParameter<?>, QueryParameterBinding<?>> parameterBindingMap;
	private final HashMap<Object, QueryParameterBinding<?>> parameterBindingMapByNameOrPosition;

	/**
	 * Constructs a QueryParameterBindings based on the passed information
	 */
	public static QueryParameterBindingsImpl from(
			ParameterMetadataImplementor parameterMetadata,
			SessionFactoryImplementor sessionFactory) {
		if ( parameterMetadata == null ) {
			throw new QueryParameterException( "Query parameter metadata cannot be null" );
		}
		return new QueryParameterBindingsImpl( sessionFactory, parameterMetadata );
	}

	private QueryParameterBindingsImpl(
			SessionFactoryImplementor sessionFactory,
			ParameterMetadataImplementor parameterMetadata) {
		this.parameterMetadata = parameterMetadata;
		final var queryParameters = parameterMetadata.getRegistrations();
		parameterBindingMap = linkedMapOfSize( queryParameters.size() );
		parameterBindingMapByNameOrPosition = mapOfSize( queryParameters.size() );
		for ( var queryParameter : queryParameters ) {
			parameterBindingMap.put( queryParameter,
					createBinding( sessionFactory, parameterMetadata, queryParameter ) );
		}
		for ( var entry : parameterBindingMap.entrySet() ) {
			final var queryParameter = entry.getKey();
			final var parameterBinding = entry.getValue();
			if ( queryParameter.isNamed() ) {
				parameterBindingMapByNameOrPosition.put( queryParameter.getName(), parameterBinding );
			}
			else if ( queryParameter.isOrdinal() ) {
				parameterBindingMapByNameOrPosition.put( queryParameter.getPosition(), parameterBinding );
			}
		}
	}

	private static <T> QueryParameterBindingImpl<T> createBinding(
			SessionFactoryImplementor factory,
			ParameterMetadataImplementor parameterMetadata,
			QueryParameter<T> parameter) {
		return new QueryParameterBindingImpl<>( parameter, factory,
				parameterMetadata.getInferredParameterType( parameter ) );
	}

	private QueryParameterBindingsImpl(
			QueryParameterBindingsImpl original,
			SessionFactoryImplementor sessionFactory) {
		this.parameterMetadata = original.parameterMetadata;
		this.parameterBindingMap = linkedMapOfSize( original.parameterBindingMap.size() );
		this.parameterBindingMapByNameOrPosition =
				mapOfSize( original.parameterBindingMapByNameOrPosition.size() );
		original.parameterBindingMap.forEach( (key, value) ->
				parameterBindingMap.put( key, createBinding( sessionFactory, value ) ) );
		parameterBindingMap.forEach( (queryParameter, parameterBinding) -> {
			if ( queryParameter.isNamed() ) {
				parameterBindingMapByNameOrPosition.put( queryParameter.getName(), parameterBinding );
			}
			else if ( queryParameter.isOrdinal() ) {
				parameterBindingMapByNameOrPosition.put( queryParameter.getPosition(), parameterBinding );
			}
		} );
	}

	private static <T> QueryParameterBindingImpl<T> createBinding(
			SessionFactoryImplementor factory, QueryParameterBinding<T> binding) {
		return new QueryParameterBindingImpl<>( binding.getQueryParameter(), factory, binding.getBindType() );
	}

	public QueryParameterBindingsImpl copyWithoutValues(SessionFactoryImplementor sessionFactory) {
		return new QueryParameterBindingsImpl( this, sessionFactory );
	}

	@Override
	public boolean isBound(QueryParameterImplementor<?> parameter) {
		return getBinding( parameter ).isBound();
	}

	@Override
	public <P> QueryParameterBinding<P> getBinding(QueryParameterImplementor<P> parameter) {
		parameter = QueryParameterBindingParameter.unwrap( parameter );
		final var binding = parameterBindingMap.get( parameter );
		if ( binding == null ) {
			throw new IllegalArgumentException(
					"Cannot create binding for parameter reference [" + parameter + "] - reference is not a parameter of this query"
			);
		}
		if ( !binding.getQueryParameter().equals( parameter ) ) {
			throw new IllegalStateException( "Parameter binding corrupted for: " + parameter.getName() );
		}
		@SuppressWarnings("unchecked") // safe because we checked the parameter
		final var castBinding = (QueryParameterBinding<P>) binding;
		return castBinding;
	}

	@Override
	public QueryParameterBinding<?> getBinding(int position) {
		final var binding = parameterBindingMapByNameOrPosition.get( position );
		if ( binding == null ) {
			// Invoke this method to throw the exception
			parameterMetadata.getQueryParameter( position );
		}
		return binding;
	}

	@Override
	public QueryParameterBinding<?> getBinding(String name) {
		final var binding = parameterBindingMapByNameOrPosition.get( name );
		if ( binding == null ) {
			// Invoke this method to throw the exception
			parameterMetadata.getQueryParameter( name );
		}
		return binding;
	}

	@Override
	public void validate() {
		for ( var entry : parameterBindingMap.entrySet() ) {
			if ( !entry.getValue().isBound() ) {
				final var queryParameter = entry.getKey();
				if ( queryParameter.isNamed() ) {
					throw new QueryParameterException(
							"No argument for named parameter ':"
								+ queryParameter.getName() + "'" );
				}
				else {
					throw new QueryParameterException(
							"No argument for ordinal parameter '?"
								+ queryParameter.getPosition() + "'" );
				}
			}
		}
	}

	@Override
	public boolean hasAnyMultiValuedBindings() {
		for ( var binding : parameterBindingMap.values() ) {
			if ( binding.isMultiValued() ) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean hasAnyTransientEntityBindings(SharedSessionContractImplementor session) {
		for ( var binding : parameterBindingMap.values() ) {
			if ( binding.isMultiValued() ) {
				for ( var value : binding.getBindValues() ) {
					if ( isTransientEntityBinding( session, binding, value ) ) {
						return true;
					}
				}
			}
			else {
				if ( isTransientEntityBinding( session, binding, binding.getBindValue() ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean isTransientEntityBinding(
			SharedSessionContractImplementor session, QueryParameterBinding<?> binding, Object value) {
		return value != null && !isHibernateProxy( value )
			&& !isUninitializedEnhancedEntity( value )
			&& binding.getBindType() instanceof EntityDomainType<?> entityDomainType
			&& session.getFactory().getMappingMetamodel()
					.getEntityDescriptor( entityDomainType.getHibernateEntityName() )
					.isTransient( value, session ) == Boolean.TRUE;
	}

	private static boolean isUninitializedEnhancedEntity(Object value) {
		return isPersistentAttributeInterceptable( value )
			&& asPersistentAttributeInterceptable( value ).$$_hibernate_getInterceptor()
					instanceof EnhancementAsProxyLazinessInterceptor enhancementInterceptor
			&& !enhancementInterceptor.isInitialized();
	}

	@Override
	public void visitBindings(BiConsumer<? super QueryParameter<?>, ? super QueryParameterBinding<?>> action) {
		parameterBindingMap.forEach( action );
	}

	@Override
	public QueryKey.ParameterBindingsMemento generateQueryKeyMemento(SharedSessionContractImplementor session) {
		// Callers with only SQL text cannot tell which implicit parameters were rendered.
		return generateQueryKeyMemento( session, null );
	}

	@Override
	public QueryKey.ParameterBindingsMemento generateQueryKeyMemento(
			SharedSessionContractImplementor session, @Nullable List<? extends JdbcParameterBinder> binders) {
		final var mutableCacheKey = new MutableCacheKeyImpl( parameterBindingMap.size() );
		addBasicValueToCacheKey( mutableCacheKey, session.getTenantIdentifierValue(),
				session.getFactory().getTenantIdentifierJavaType(), session );
		if ( binders == null ) {
			addSessionChangeset( mutableCacheKey, session );
		}
		else {
			for ( int i = 0; i < binders.size(); i++ ) {
				binders.get( i ).addToQueryCacheKey( mutableCacheKey, i, session );
			}
		}
		handleQueryParameters( session, mutableCacheKey );
		if ( binders == null ) {
			// With a translated statement, its filter parameters contribute their own values.
			handleFilterParameters( session, mutableCacheKey );
		}
		// Finally, build the overall cache key
		return mutableCacheKey.build();
	}

	private static void addSessionChangeset(MutableCacheKeyBuilder key, SharedSessionContractImplementor session) {
		final Object changeset = session.getLoadQueryInfluencers().getTemporalIdentifier();
		if ( changeset == AuditLog.ALL_CHANGESETS ) {
			key.addValue( AuditLog.ALL_CHANGESETS );
			key.addHashCode( 1 );
		}
		else if ( changeset != null ) {
			final var factory = session.getFactory();
			final var javaType = factory.getTypeConfiguration().getJavaTypeRegistry()
					.getDescriptor( factory.getChangesetCoordinator().getIdentifierType() );
			addBasicValueToCacheKey( key, changeset, javaType, session );
		}
		else {
			key.addValue( null );
			key.addHashCode( 0 );
		}
	}

	private void handleQueryParameters(SharedSessionContractImplementor session, MutableCacheKeyImpl mutableCacheKey) {
		final var typeConfiguration = session.getFactory().getTypeConfiguration();
		// We know that parameters are consumed in processing order;
		// this ensures the consistency of generated cache keys
		for ( var entry : parameterBindingMap.entrySet() ) {
			final var queryParameter = entry.getKey();
			final var binding = entry.getValue();
			assert binding.isBound() : "Found unbound query parameter while generating cache key";
			final var override = mutableCacheKey.parameterTypes == null
					? null : mutableCacheKey.parameterTypes.get( queryParameter );
			final var mappingType = override != null ? override
					: determineMappingType( binding, queryParameter, typeConfiguration );
			if ( binding.isMultiValued() ) {
				for ( Object bindValue : binding.getBindValues() ) {
					assert bindValue != null;
					mappingType.addToCacheKey( mutableCacheKey, bindValue, session );
				}
			}
			else {
				final Object bindValue = binding.getBindValue();
				mappingType.addToCacheKey( mutableCacheKey, bindValue, session );
			}
		}
	}

	private static void handleFilterParameters(SharedSessionContractImplementor session, MutableCacheKeyImpl mutableCacheKey) {
		// Note: The following loops rely on getEnabledFilters() and getParameters() to return sorted maps
		final var loadQueryInfluencers = session.getLoadQueryInfluencers();
		for ( var entry : loadQueryInfluencers.getEnabledFilters().entrySet() ) {
			final var filter = (FilterImpl) entry.getValue();
			final var filterDefinition = filter.getFilterDefinition();
			for ( var paramEntry : filter.getParameters().entrySet() ) {
				final String parameterName = paramEntry.getKey();
				final Object paramValue = paramEntry.getValue();
				final var jdbcMapping = filterDefinition.getParameterJdbcMapping( parameterName );
				assert jdbcMapping != null :
						// should not happen because FilterImpl protects against it
						"Undefined filter parameter '" + parameterName + "'";
				addBasicValueToCacheKey( mutableCacheKey, paramValue, jdbcMapping, session );
			}
		}
	}

	private static MappingModelExpressible<?> determineMappingType(
			QueryParameterBinding<?> binding, QueryParameter<?> queryParameter, TypeConfiguration typeConfiguration) {
		final var bindType = binding.getBindType();
		if ( bindType instanceof MappingModelExpressible<?> mappingModelExpressible ) {
			return mappingModelExpressible;
		}

		final var type = binding.getType();
		if ( type != null ) {
			return type;
		}

		if ( bindType instanceof JavaTypedExpressible<?> javaTypedExpressible ) {
			final var javaTypeClass = javaTypedExpressible.getExpressibleJavaType().getJavaTypeClass();
			if ( javaTypeClass != null ) {
				// avoid dynamic models
				return typeConfiguration.getBasicTypeForJavaType( javaTypeClass );
			}
		}

		if ( binding.isMultiValued() ) {
			final var iterator = binding.getBindValues().iterator();
			final Object firstNonNullBindValue = iterator.hasNext() ? iterator.next() : null;
			if ( firstNonNullBindValue != null ) {
				return typeConfiguration.getBasicTypeForJavaType( firstNonNullBindValue.getClass() );
			}
		}
		else if ( binding.getBindValue() != null ) {
			return typeConfiguration.getBasicTypeForJavaType( binding.getBindValue().getClass() );
		}

		if ( bindType == null ) {
			if ( queryParameter.isNamed() ) {
				throw new QueryParameterException(
						"Could not determine mapping type for named parameter ':"
							+ queryParameter.getName() + "'" );
			}
			else {
				throw new QueryParameterException(
						"Could not determine mapping type for ordinal parameter '?"
							+ queryParameter.getPosition() + "'" );
			}
		}

		return typeConfiguration.getBasicTypeForJavaType( bindType.getJavaType() );
	}

	/// A JDBC binder can require a specific cache representation for a parameter
	/// even when another occurrence of the parameter determines its bind type.
	public interface QueryCacheKeyBuilder extends MutableCacheKeyBuilder {
		void registerParameterType(QueryParameter<?> parameter, MappingModelExpressible<?> type);
	}

	private static class MutableCacheKeyImpl implements QueryCacheKeyBuilder {

		final List<Object> values;
		private HashMap<QueryParameter<?>, MappingModelExpressible<?>> parameterTypes;
		int hashCode;

		public MutableCacheKeyImpl(int parameterBindingMapSize) {
			values = new ArrayList<>( parameterBindingMapSize );
		}

		@Override
		public void registerParameterType(QueryParameter<?> parameter, MappingModelExpressible<?> type) {
			if ( parameterTypes == null ) {
				parameterTypes = new HashMap<>();
			}
			parameterTypes.putIfAbsent( parameter, type );
		}

		@Override
		public void addValue(Object value) {
			values.add( value );
		}

		@Override
		public void addHashCode(int hashCode) {
			this.hashCode = 37 * this.hashCode + hashCode;
		}

		@Override
		public QueryKey.ParameterBindingsMemento build() {
			return new ParameterBindingsMementoImpl( values.toArray( new Object[0] ), hashCode );
		}
	}

	private static class ParameterBindingsMementoImpl implements QueryKey.ParameterBindingsMemento {
		final Object[] values;
		final int hashCode;

		private ParameterBindingsMementoImpl(Object[] values, int hashCode) {
			this.values = values;
			this.hashCode = hashCode;
		}

		@Override
		public boolean equals(Object that) {
			if ( this == that ) {
				return true;
			}
			else if ( that == null ) {
				return false;
			}
			else if ( !(that instanceof ParameterBindingsMementoImpl queryKey) ) {
				return false;
			}
			else if ( hashCode != queryKey.hashCode ) {
				return false;
			}
			else {
				return Arrays.deepEquals( values, queryKey.values );
			}
		}

		@Override
		public int hashCode() {
			return hashCode;
		}
	}
}

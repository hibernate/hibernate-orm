package org.hibernate.engine.spi;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import org.hibernate.MappingException;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.resource.beans.spi.ManagedBean;

import jakarta.annotation.Nullable;

import static java.util.Collections.emptyMap;
import static org.hibernate.internal.util.StringHelper.JAVA_IDENTIFIER_PATTERN;

/**
 * Represents the definition of a {@link org.hibernate.Filter filter}.
 * This information includes the {@linkplain #filterName name} of the
 * filter, along with the {@linkplain #getParameterJdbcMapping(String)
 * names} and {@linkplain #getParameterJdbcMapping(String) types} of
 * every parameter of the filter. A filter may optionally have a
 * {@linkplain #defaultFilterCondition default condition}.
 *
 * @see org.hibernate.annotations.FilterDef
 * @see org.hibernate.Filter
 *
 * @author Steve Ebersole
 */
public class FilterDefinition implements org.hibernate.engine.FilterDefinition, Serializable {
	private final @Nonnull String filterName;
	private final @Nonnull String defaultFilterCondition;
	private final @Nonnull Map<String, JdbcMapping> explicitParamJaMappings = new HashMap<>();
	private final @Nonnull Map<String, ManagedBean<? extends Supplier<?>>> parameterResolverMap = new HashMap<>();
	private final boolean autoEnabled;
	private final boolean applyToLoadByKey;

	/**
	 * Construct a new FilterDefinition instance.
	 *
	 * @param name The name of the filter for which this configuration is in effect.
	 */
	public FilterDefinition(
			@Nonnull String name,
			@Nonnull String defaultCondition,
			@Nullable Map<String, JdbcMapping> explicitParamJaMappings) {
		this( name, defaultCondition, false, false, explicitParamJaMappings, emptyMap() );
	}

	public FilterDefinition(
			@Nonnull String name,
			@Nonnull String defaultCondition,
			boolean autoEnabled,
			boolean applyToLoadByKey,
			@Nullable Map<String, JdbcMapping> explicitParamJaMappings,
			@Nullable Map<String, ManagedBean<? extends  Supplier<?>>> parameterResolverMap) {
		this.filterName = name;
		this.defaultFilterCondition = defaultCondition;
		if ( explicitParamJaMappings != null ) {
			for ( var parameterName : explicitParamJaMappings.keySet() ) {
				if ( !JAVA_IDENTIFIER_PATTERN.matcher( parameterName ).matches() ) {
					throw new MappingException( "Parameter name '" + parameterName + "' of filter '"
							+ name + "' must be a valid JPQL identifier" );
				}
			}
			this.explicitParamJaMappings.putAll( explicitParamJaMappings );
		}
		if ( parameterResolverMap != null ) {
			this.parameterResolverMap.putAll( parameterResolverMap );
		}
		this.autoEnabled = autoEnabled;
		this.applyToLoadByKey = applyToLoadByKey;
	}

	/**
	 * Get the name of the filter this configuration defines.
	 *
	 * @return The filter name for this configuration.
	 */
	@Override
	@Nonnull
	public String getFilterName() {
		return filterName;
	}

	/**
	 * Get a set of the parameters defined by this configuration.
	 *
	 * @return The parameters named by this configuration.
	 */
	@Override
	@Nonnull
	public Set<String> getParameterNames() {
		return explicitParamJaMappings.keySet();
	}

	/**
	 * Retrieve the type of the named parameter defined for this filter.
	 *
	 * @param parameterName The name of the filter parameter for which to return the type.
	 *
	 * @return The type of the named parameter.
	 */
	public @Nullable JdbcMapping getParameterJdbcMapping(String parameterName) {
		return explicitParamJaMappings.get( parameterName );
	}

	public @Nullable Supplier<?> getParameterResolver(String parameterName) {
		final var resolver = parameterResolverMap.get( parameterName );
		return resolver == null ? null : resolver.getBeanInstance();
	}

	@Override
	@Nonnull
	public String getDefaultFilterCondition() {
		return defaultFilterCondition;
	}

	/**
	 * Get a flag that defines if the filter should be applied
	 * on direct fetches or not.
	 *
	 * @return The flag value.
	 */
	@Override
	public boolean isAppliedToLoadByKey() {
		return applyToLoadByKey;
	}

	/**
	 * Called before binding a JDBC parameter
	 *
	 * @param value the argument to the parameter, as set via {@link org.hibernate.Filter#setParameter(String, Object)}
	 * @return the argument that will actually be bound to the parameter
	 */
	public Object processArgument(Object value) {
		return value;
	}

	/**
	 * Get a flag that defines if the filter should be enabled by default.
	 *
	 * @return The flag value.
	 */
	@Override
	public boolean isAutoEnabled() {
		return autoEnabled;
	}

}

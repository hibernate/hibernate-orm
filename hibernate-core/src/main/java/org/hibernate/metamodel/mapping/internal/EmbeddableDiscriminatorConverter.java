package org.hibernate.metamodel.mapping.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.HibernateException;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.metamodel.mapping.DiscriminatorConverter;
import org.hibernate.metamodel.mapping.DiscriminatorValueDetails;
import org.hibernate.metamodel.mapping.EmbeddableDiscriminatorMapping;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/// Handles conversion of discriminator values for embeddable subtype classes
/// to their domain-typed form.
///
/// @author Marco Belladelli
/// @author Steve Ebersole
/// @see EmbeddableDiscriminatorMapping
public class EmbeddableDiscriminatorConverter<O, R> extends DiscriminatorConverter<O, R> {
	public static <O, R> EmbeddableDiscriminatorConverter<O, R> fromValueMappings(
			String discriminatedType,
			JavaType<O> domainJavaType,
			BasicType<R> underlyingJdbcMapping,
			Map<Object, String> valueMappings,
			ServiceRegistry serviceRegistry) {
		final var classLoaderService = serviceRegistry.requireService( ClassLoaderService.class );
		return fromValueMappings(
				discriminatedType,
				domainJavaType,
				underlyingJdbcMapping,
				valueMappings,
				classLoaderService::classForName
		);
	}

	public static <O, R> EmbeddableDiscriminatorConverter<O, R> fromValueMappings(
			String discriminatedType,
			JavaType<O> domainJavaType,
			BasicType<R> underlyingJdbcMapping,
			Map<Object, String> valueMappings,
			Function<String, Class<?>> classResolver) {
		final List<EmbeddableDiscriminatorValueDetailsImpl> valueDetailsList = new ArrayList<>( valueMappings.size() );
		valueMappings.forEach( (value, embeddableClassName) ->
				valueDetailsList.add( new EmbeddableDiscriminatorValueDetailsImpl( value,
						classResolver.apply( embeddableClassName ) ) ) );
		return new EmbeddableDiscriminatorConverter<>(
				discriminatedType,
				domainJavaType,
				underlyingJdbcMapping.getJavaTypeDescriptor(),
				valueDetailsList
		);
	}

	private final Map<Object, EmbeddableDiscriminatorValueDetailsImpl> discriminatorValueToDetailsMap;
	private final Map<String, EmbeddableDiscriminatorValueDetailsImpl> embeddableClassNameToDetailsMap;

	public EmbeddableDiscriminatorConverter(
			String discriminatorName,
			JavaType<O> domainJavaType,
			JavaType<R> relationalJavaType,
			List<EmbeddableDiscriminatorValueDetailsImpl> valueMappings) {
		super( discriminatorName, domainJavaType, relationalJavaType );
		discriminatorValueToDetailsMap = new HashMap<>( valueMappings.size() );
		embeddableClassNameToDetailsMap = new HashMap<>( valueMappings.size() );
		valueMappings.forEach( valueDetails -> {
			discriminatorValueToDetailsMap.put( valueDetails.getValue(), valueDetails );
			embeddableClassNameToDetailsMap.put( valueDetails.getIndicatedEntityName(), valueDetails );
		} );
	}

	@Nonnull
	@Override
	public O toDomainValue(@Nullable R relationalForm) {
		assert relationalForm == null || getRelationalJavaType().isInstance( relationalForm );
		final var matchingValueDetails = getDetailsForDiscriminatorValue( relationalForm );
		if ( matchingValueDetails == null ) {
			throw new IllegalStateException( "Could not resolve discriminator value" );
		}
		//noinspection unchecked
		return (O) matchingValueDetails.getEmbeddableClass();
	}

	@Nonnull
	@Override
	public EmbeddableDiscriminatorValueDetailsImpl getDetailsForDiscriminatorValue(@Nullable Object relationalValue) {
		final var valueMatch = discriminatorValueToDetailsMap.get( relationalValue );
		if ( valueMatch != null ) {
			return valueMatch;
		}
		throw new HibernateException( "Unrecognized discriminator value: " + relationalValue );
	}

	@Nonnull
	@Override
	public DiscriminatorValueDetails getDetailsForEntityName(@Nonnull String embeddableClassName) {
		final var valueDetails = findDetailsForEntityName( embeddableClassName );
		if ( valueDetails != null ) {
			return valueDetails;
		}
		throw new AssertionFailure( "Unrecognized embeddable class: " + embeddableClassName );
	}

	@Nullable
	@Override
	public DiscriminatorValueDetails findDetailsForEntityName(@Nonnull String embeddableClassName) {
		return embeddableClassNameToDetailsMap.get( embeddableClassName );
	}

	@Override
	public void forEachValueDetail(@Nonnull Consumer<DiscriminatorValueDetails> consumer) {
		discriminatorValueToDetailsMap.forEach( (value, detail) -> consumer.accept( detail ) );
	}

	@Nullable
	@Override
	public <X> X fromValueDetails(@Nonnull Function<DiscriminatorValueDetails, X> handler) {
		for ( var detail : discriminatorValueToDetailsMap.values() ) {
			final X result = handler.apply( detail );
			if ( result != null ) {
				return result;
			}
		}
		return null;
	}

	@Nullable
	@Override
	protected String getEntityName(@Nullable O domainForm) {
		if ( domainForm == null ) {
			return null;
		}
		else if ( domainForm instanceof Class<?> clazz ) {
			return clazz.getName();
		}
		else if ( domainForm instanceof String name ) {
			return name;
		}
		else {
			throw new IllegalArgumentException( "Illegal discriminator value: " + domainForm );
		}
	}
}

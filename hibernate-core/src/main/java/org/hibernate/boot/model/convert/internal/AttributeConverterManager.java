package org.hibernate.boot.model.convert.internal;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.AttributeConverter;
import org.hibernate.AnnotationException;
import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.boot.model.convert.spi.AutoApplicableConverterDescriptor;
import org.hibernate.boot.model.convert.spi.ConverterAutoApplyHandler;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.boot.model.convert.spi.RegisteredConversion;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.models.spi.MemberDetails;

import static java.util.Collections.emptyList;
import static org.hibernate.internal.util.GenericsHelper.typeArguments;
import static org.hibernate.internal.util.GenericsHelper.actualMemberType;
import static org.hibernate.boot.mapping.internal.BootMappingConverterLogging.BOOT_MAPPING_CONVERTER_LOGGER;

/**
 * @implNote It is important that all {@link RegisteredConversion} be registered
 * prior to attempts to register any {@link ConverterDescriptor}
 *
 * @author Steve Ebersole
 */
public class AttributeConverterManager implements ConverterAutoApplyHandler {

	private Map<Class<?>, ConverterDescriptor<?,?>> attributeConverterDescriptorsByClass;
	private Map<Type, RegisteredConversion> registeredConversionsByDomainType;

	public RegisteredConversion findRegisteredConversion(Class<?> domainType) {
		return registeredConversionsByDomainType == null ? null : registeredConversionsByDomainType.get( domainType );
	}

	public void addConverter(ConverterDescriptor<?,?> descriptor) {
		final var converterClass = descriptor.getAttributeConverterClass();
		if ( BOOT_MAPPING_CONVERTER_LOGGER.isTraceEnabled() ) {
			BOOT_MAPPING_CONVERTER_LOGGER.registeringAttributeConverter( converterClass.getName() );
		}

		if ( registeredConversionsByDomainType != null ) {
			final var domainType = descriptor.getDomainValueResolvedType();
			final var registeredConversion = registeredConversionsByDomainType.get( domainType );
			if ( registeredConversion != null ) {
				// we can skip registering the converter, the RegisteredConversion will always take precedence
				if ( BOOT_MAPPING_CONVERTER_LOGGER.isDebugEnabled() ) {
					BOOT_MAPPING_CONVERTER_LOGGER.skippingAutoApplyConverterRegistration( converterClass.getName() );
				}
				return;
			}
		}

		if ( attributeConverterDescriptorsByClass == null ) {
			attributeConverterDescriptorsByClass = new ConcurrentHashMap<>();
		}

		final Object old = attributeConverterDescriptorsByClass.put( converterClass, descriptor );
		if ( old != null ) {
			throw new HibernateException(
					String.format(
							Locale.ENGLISH,
							"AttributeConverter class [%s] registered multiple times",
							converterClass
					)
			);
		}
	}

	public void addRegistration(RegisteredConversion conversion) {
		if ( registeredConversionsByDomainType == null ) {
			registeredConversionsByDomainType = new ConcurrentHashMap<>();
		}

		final var domainType = getDomainType( conversion );
		checkNotOverriding( conversion, domainType );
		// See if we have a matching entry in attributeConverterDescriptorsByClass.
		// If so, remove it. The conversion being registered will always take precedence.
		if ( attributeConverterDescriptorsByClass != null ) {
			final var removed = attributeConverterDescriptorsByClass.remove( conversion.getConverterType() );
			if ( removed != null && BOOT_MAPPING_CONVERTER_LOGGER.isDebugEnabled() ) {
				BOOT_MAPPING_CONVERTER_LOGGER.autoApplyConverterRemovedByRegistration(
						removed.getAttributeConverterClass().getName() );
			}
		}
		registeredConversionsByDomainType.put( domainType, conversion );
	}

	private void checkNotOverriding(RegisteredConversion conversion, Type domainType) {
		// make sure we are not overriding a previous conversion registration
		final var existingRegistration = registeredConversionsByDomainType.get( domainType );
		if ( existingRegistration != null ) {
			final String converterTypeName = conversion.getConverterType().getName();
			if ( !conversion.equals( existingRegistration ) ) {
				throw new AnnotationException( "Conflicting '@ConverterRegistration' descriptors for attribute converter '"
												+ converterTypeName + "'" );
			}
			else {
				BOOT_MAPPING_CONVERTER_LOGGER.skippingDuplicateConverterRegistration( converterTypeName );
			}
		}
	}

	private static Type getDomainType(RegisteredConversion conversion) {
		// the registration did not define an explicit domain-type, so inspect the converter
		return conversion.getExplicitDomainType().equals( void.class )
				? typeArguments( AttributeConverter.class, conversion.getConverterType() )[0]
				: conversion.getExplicitDomainType();
	}

	private Collection<ConverterDescriptor<?,?>> converterDescriptors() {
		return attributeConverterDescriptorsByClass == null
				? emptyList()
				: attributeConverterDescriptorsByClass.values();
	}

	enum ConversionSite {
		ATTRIBUTE,
		COLLECTION_ELEMENT,
		MAP_KEY;

		public String getSiteDescriptor() {
			return switch ( this ) {
				case ATTRIBUTE -> "basic attribute";
				case COLLECTION_ELEMENT -> "collection attribute's element";
				case MAP_KEY -> "map attribute's key";
			};
		}
	}

	@Override
	public ConverterDescriptor<?,?> findAutoApplyConverterForAttribute(
			MemberDetails attributeMember,
			MetadataBuildingContext context) {
		return locateMatchingConverter(
				attributeMember,
				ConversionSite.ATTRIBUTE,
				(autoApplyDescriptor) ->
						autoApplyDescriptor.getAutoAppliedConverterDescriptorForAttribute( attributeMember, context )
		);
	}

	private ConverterDescriptor<?,?> locateMatchingConverter(
			MemberDetails memberDetails,
			Type resolvedType,
			MetadataBuildingContext context
	) {
		if ( registeredConversionsByDomainType != null ) {
			final var registration = registeredConversionsByDomainType.get( resolvedType );
			if ( registration != null ) {
				return registration.isAutoApply() ? registration.getConverterDescriptor() : null;
			}
		}
		final List<ConverterDescriptor<?, ?>> matches = new ArrayList<>();
		for ( var descriptor : converterDescriptors() ) {
			final var autoApply = descriptor.getAutoApplyDescriptor();
			final var match = autoApply instanceof AutoApplicableConverterDescriptorStandardImpl standard
					? standard.getAutoAppliedConverterDescriptorForType( resolvedType )
					: autoApply.getAutoAppliedConverterDescriptorForAttribute( memberDetails, context );
			if ( match != null ) {
				matches.add( descriptor );
			}
		}
		return pickUniqueMatch( memberDetails, ConversionSite.ATTRIBUTE, matches );
	}

	@Internal
	public ConverterDescriptor<?, ?> findAutoApplyConverterForAttribute(
			MemberDetails member,
			Type resolvedType,
			MetadataBuildingContext context
	) {
		return locateMatchingConverter( member, resolvedType, context );
	}

	private ConverterDescriptor<?,?> locateMatchingConverter(
			MemberDetails memberDetails,
			ConversionSite conversionSite,
			Function<AutoApplicableConverterDescriptor, ConverterDescriptor<?,?>> matcher) {
		if ( registeredConversionsByDomainType != null ) {
			// we had registered conversions - see if any of them match and, if so, use that conversion
			final var resolveAttributeType = actualMemberType( memberDetails );
			final var registrationForDomainType =
					registeredConversionsByDomainType.get( resolveAttributeType );
			if ( registrationForDomainType != null ) {
				return registrationForDomainType.isAutoApply()
						? registrationForDomainType.getConverterDescriptor()
						: null;
			}
		}

		return pickUniqueMatch( memberDetails, conversionSite,
				getMatches( memberDetails, conversionSite, matcher ) );
	}

	private static ConverterDescriptor<?,?> pickUniqueMatch(
			MemberDetails memberDetails,
			ConversionSite conversionSite,
			List<ConverterDescriptor<?,?>> matches) {
		return switch ( matches.size() ) {
			case 0 -> null;
			case 1 -> matches.get( 0 );
			default -> {
				final var filtered =
						matches.stream()
								.filter( match -> !match.overrideable() )
								.toList();
				if ( filtered.size() == 1 ) {
					yield filtered.get( 0 );
				}
				else {
					// otherwise, we had multiple matches
					throw new HibernateException(
							String.format(
									Locale.ROOT,
									"Multiple auto-apply converters matched %s [%s.%s] : %s",
									conversionSite.getSiteDescriptor(),
									memberDetails.getDeclaringType().getName(),
									memberDetails.getName(),
									matches.stream().map( value -> value.getAttributeConverterClass().getName() )
											.collect( Collectors.joining( ", " ) )
							)
					);
				}
			}
		};
	}

	private List<ConverterDescriptor<?,?>> getMatches(
			MemberDetails memberDetails,
			ConversionSite conversionSite,
			Function<AutoApplicableConverterDescriptor,
			ConverterDescriptor<?,?>> matcher) {
		final List<ConverterDescriptor<?,?>> matches = new ArrayList<>();
		for ( var descriptor : converterDescriptors() ) {
			if ( BOOT_MAPPING_CONVERTER_LOGGER.isTraceEnabled() ) {
				BOOT_MAPPING_CONVERTER_LOGGER.checkingAutoApplyAttributeConverter(
						descriptor.getAttributeConverterClass().getName(),
						descriptor.getDomainValueResolvedType().getTypeName(),
						conversionSite.getSiteDescriptor(),
						memberDetails.getDeclaringType().getName(),
						memberDetails.getName(),
						memberDetails.getType().getName()
				);
			}
			final var match = matcher.apply( descriptor.getAutoApplyDescriptor() );
			if ( match != null ) {
				matches.add( descriptor );
			}
		}
		return matches;
	}

	@Override
	public ConverterDescriptor<?,?> findAutoApplyConverterForCollectionElement(
			MemberDetails attributeMember,
			MetadataBuildingContext context) {
		return locateMatchingConverter(
				attributeMember,
				ConversionSite.COLLECTION_ELEMENT,
				(autoApplyDescriptor) ->
						autoApplyDescriptor.getAutoAppliedConverterDescriptorForCollectionElement( attributeMember, context )
		);
	}

	@Override
	public ConverterDescriptor<?,?> findAutoApplyConverterForMapKey(
			MemberDetails attributeMember,
			MetadataBuildingContext context) {
		return locateMatchingConverter(
				attributeMember,
				ConversionSite.MAP_KEY,
				(autoApplyDescriptor) ->
						autoApplyDescriptor.getAutoAppliedConverterDescriptorForMapKey( attributeMember, context )
		);
	}

}

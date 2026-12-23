package org.hibernate.boot.serial.internal;

import java.io.Serializable;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.boot.model.internal.TemporalPolicyResolver;
import org.hibernate.boot.pipeline.internal.MappingResolutionOptions;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Value;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.type.internal.TemporalPolicySettings;
import org.hibernate.type.internal.TemporalPreservationSettings;

import static org.hibernate.cfg.MappingSettings.JAVA_TIME_USE_DIRECT_JDBC;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/// Resolved temporal defaults and per-source policies, independent of producer services.
///
/// @author Steve Ebersole
final class TemporalMappingSnapshot implements Serializable {
	private final Map<String, Object> settings;
	private final List<Policy> policies;

	private TemporalMappingSnapshot(Map<String, Object> settings, List<Policy> policies) {
		this.settings = Map.copyOf( settings );
		this.policies = List.copyOf( policies );
	}

	static TemporalMappingSnapshot capture(MetadataImpl metadata, MappingResolutionSnapshot resolutions) {
		final MappingResolutionOptions options = metadata.getMappingResolutionOptions();
		final var original = options.getMappingSettings();
		final var temporal = options.getTemporalPreservationSettings();
		final var settings = new HashMap<String, Object>();
		settings.put( TEMPORAL_PRESERVATION, temporal.preservationEnabled() );
		settings.put( JAVA_TIME_USE_DIRECT_JDBC, temporal.directJdbcPreferred() );
		settings.put( TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME, TemporalPolicySettings.resolve( original, OffsetTime.class ).policy() );
		settings.put( TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME, TemporalPolicySettings.resolve( original, OffsetDateTime.class ).policy() );
		settings.put( TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME, TemporalPolicySettings.resolve( original, ZonedDateTime.class ).policy() );
		final var policies = new ArrayList<Policy>();
		if ( temporal.preservationEnabled() ) {
			resolutions.basicValueRecipes().forEach( (role, recipe) -> {
				final var source = recipe.source();
				final var javaClass = source == null ? null : source.sourceJavaType().rawJavaClass();
				if ( TemporalPolicySettings.appliesTo( javaClass ) ) {
					policies.add( new Policy(
							source.member(),
							javaClass,
							role.getFullPath(),
							TemporalPolicyResolver.resolve( source.member(), javaClass, original, role.getFullPath() ).policy()
					) );
				}
			} );
			final Set<Value> visited = Collections.newSetFromMap( new IdentityHashMap<>() );
			for ( var entity : metadata.getEntityBindings() ) {
				for ( var property : entity.getPropertyClosure() ) {
					captureComponents(
							property.getValue(),
							findMember( metadata.getBootstrapContext().getModelsContext(), entity.getClassName(), property.getName() ),
							metadata.getBootstrapContext().getModelsContext(),
							original,
							policies,
							visited
					);
				}
			}
		}
		return new TemporalMappingSnapshot( settings, policies );
	}

	private static void captureComponents(
			Value value,
			MemberDetails member,
			ModelsContext models,
			Map<String, Object> settings,
			List<Policy> policies,
			Set<Value> visited
	) {
		if ( value == null || !visited.add( value ) ) {
			return;
		}
		if ( value instanceof Collection collection ) {
			captureComponents( collection.getElement(), member, models, settings, policies, visited );
		}
		else if ( value instanceof Component component ) {
			final var customType = component.getCompositeUserType();
			if ( customType != null && TemporalPolicySettings.appliesTo( customType.returnedClass() ) ) {
				final var javaClass = customType.returnedClass();
				final var role = String.valueOf( component.getMappingRole() );
				policies.add( new Policy(
						member,
						javaClass,
						role,
						TemporalPolicyResolver.resolve( member, javaClass, settings, role ).policy()
				) );
			}
			else {
				for ( var property : component.getProperties() ) {
					captureComponents(
							property.getValue(),
							findMember( models, component.getComponentClassName(), property.getName() ),
							models,
							settings,
							policies,
							visited
					);
				}
			}
		}
	}

	private static MemberDetails findMember(ModelsContext models, String className, String attributeName) {
		if ( className == null ) {
			return null;
		}
		for ( var type = models.getClassDetailsRegistry().findClassDetails( className ); type != null; type = type.getSuperClass() ) {
			MemberDetails fallback = null;
			final var members = new ArrayList<MemberDetails>( type.getFields() );
			members.addAll( type.getMethods() );
			for ( var member : members ) {
				if ( attributeName.equals( member.resolveAttributeName() ) ) {
					if ( !member.getDirectAnnotationUsages().isEmpty() ) {
						return member;
					}
					if ( fallback == null ) {
						fallback = member;
					}
				}
			}
			if ( fallback != null ) {
				return fallback;
			}
		}
		return null;
	}

	Map<String, Object> resolve(Map<String, Object> consumer) {
		TemporalPreservationSettings.resolve( consumer );
		TemporalPolicySettings.validate( consumer );
		final var effective = new HashMap<>( settings );
		for ( var key : List.of( TEMPORAL_PRESERVATION, JAVA_TIME_USE_DIRECT_JDBC ) ) {
			if ( consumer.get( key ) != null && getBoolean( key, consumer ) != getBoolean( key, settings ) ) {
				throw rebuild( key );
			}
		}
		for ( var key : List.of(
				TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME,
				TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME,
				TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME
		) ) {
			if ( consumer.get( key ) != null ) {
				effective.put( key, consumer.get( key ) );
			}
			else if ( consumer.get( TEMPORAL_PRESERVATION_POLICY ) != null ) {
				effective.put( key, consumer.get( TEMPORAL_PRESERVATION_POLICY ) );
			}
		}
		for ( var policy : policies ) {
			if ( TemporalPolicyResolver.resolve( policy.member(), policy.javaClass(), effective, policy.role() ).policy()
					!= policy.policy() ) {
				throw rebuild( policy.role() );
			}
		}
		return Map.copyOf( effective );
	}

	private static IllegalStateException rebuild(String role) {
		return new IllegalStateException( "Temporal setting conflicts with archived mapping '" + role
				+ "'; rebuild the archive from mapping sources" );
	}

	private record Policy(
			MemberDetails member,
			Class<?> javaClass,
			String role,
			TemporalPreservationPolicy.Type policy
	) implements Serializable {
	}
}

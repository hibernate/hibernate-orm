package org.hibernate.boot.serial.internal;

import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.boot.mapping.internal.TemporalMappingAnalysis;
import org.hibernate.boot.mapping.internal.TemporalMappingSettings;
import org.hibernate.boot.model.internal.TemporalPolicyResolver;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.type.internal.TemporalPolicySettings;
import org.hibernate.type.internal.TemporalPreservationSettings;

import static org.hibernate.cfg.MappingSettings.JAVA_TIME_USE_DIRECT_JDBC;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/// Resolved temporal defaults and per-source policies, independent of producer services.
///
/// @author Steve Ebersole
final class TemporalMappingSnapshot implements Serializable {
	@Serial
	private static final long serialVersionUID = 125502359621077043L;
	private final Map<String, Object> settings;
	private final List<Policy> policies;

	private TemporalMappingSnapshot(Map<String, Object> settings, List<Policy> policies) {
		this.settings = Map.copyOf( settings );
		this.policies = List.copyOf( policies );
	}

	static TemporalMappingSnapshot capture(MetadataImpl metadata, MappingResolutionSnapshot resolutions) {
		final var options = metadata.getMappingResolutionOptions();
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
			for ( var policy : TemporalMappingAnalysis.from( metadata ).policies( original ) ) {
				policies.add( new Policy( policy.member(), policy.javaClass(), policy.role(), policy.selection().policy() ) );
			}
		}
		return new TemporalMappingSnapshot( settings, policies );
	}

	void validateRestored(MetadataImpl metadata) {
		if ( getBoolean( TEMPORAL_PRESERVATION, settings ) ) {
			// A legacy format-4 list can omit converted storage or contain an unmapped
			// backing field. Reconstruct every baseline choice from the bound graph.
			final var candidate = metadata.getMappingResolutionOptions().getMappingSettings();
			for ( var policy : TemporalMappingAnalysis.from( metadata ).policies( settings ) ) {
				if ( TemporalPolicyResolver.resolve( policy.member(), policy.javaClass(), candidate, policy.role() ).policy()
						!= policy.selection().policy() ) {
					throw rebuild( policy.role() );
				}
			}
		}
	}

	Map<String, Object> resolve(Map<String, Object> consumer) {
		final var conflict = TemporalMappingSettings.conflictingFlag( TemporalPreservationSettings.resolve( settings ), consumer );
		TemporalPolicySettings.validate( consumer );
		if ( conflict != null ) {
			throw rebuild( conflict );
		}
		return TemporalMappingSettings.policySettings( settings, consumer );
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

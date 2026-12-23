package org.hibernate.boot.mapping.internal;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.boot.model.internal.TemporalPolicyResolver;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.config.internal.ConfigurationServiceImpl;
import org.hibernate.internal.util.config.ConfigurationHelper;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.internal.TemporalPolicySettings;
import org.hibernate.type.internal.TemporalPreservationSettings;

import static org.hibernate.cfg.MappingSettings.JAVA_TIME_USE_DIRECT_JDBC;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME;
import static org.hibernate.internal.util.config.ConfigurationHelper.getBoolean;

/// Settings handoffs and compatibility for an already-resolved temporal mapping.
///
/// @author Steve Ebersole
@Internal
public final class TemporalMappingSettings {
	private static final List<String> POLICY_KEYS = List.of(
			TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME,
			TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME,
			TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME
	);

	private TemporalMappingSettings() {
	}

	public static Map<String, Object> request(Map<?, ?> settings) {
		final var request = new HashMap<String, Object>();
		for ( var key : List.of(
				TEMPORAL_PRESERVATION, JAVA_TIME_USE_DIRECT_JDBC, TEMPORAL_PRESERVATION_POLICY,
				TEMPORAL_PRESERVATION_POLICY_OFFSET_TIME, TEMPORAL_PRESERVATION_POLICY_OFFSET_DATETIME,
				TEMPORAL_PRESERVATION_POLICY_ZONED_DATETIME
		) ) {
			if ( settings.get( key ) != null ) {
				request.put( key, settings.get( key ) );
			}
		}
		return Map.copyOf( request );
	}

	/// A non-null result identifies an explicit flag incompatible with the mapping.
	public static String conflictingFlag(TemporalPreservationSettings baseline, Map<?, ?> request) {
		TemporalPreservationSettings.resolve( request );
		if ( request.get( TEMPORAL_PRESERVATION ) != null
				&& getBoolean( TEMPORAL_PRESERVATION, request ) != baseline.preservationEnabled() ) {
			return TEMPORAL_PRESERVATION;
		}
		if ( request.get( JAVA_TIME_USE_DIRECT_JDBC ) != null
				&& getBoolean( JAVA_TIME_USE_DIRECT_JDBC, request ) != baseline.directJdbcPreferred() ) {
			return JAVA_TIME_USE_DIRECT_JDBC;
		}
		return null;
	}

	/// Overrides apply to the archived/mapping defaults, not to registry defaults.
	public static Map<String, Object> policySettings(Map<?, ?> baseline, Map<?, ?> request) {
		final var result = new HashMap<>( request( baseline ) );
		for ( var key : POLICY_KEYS ) {
			if ( request.get( key ) != null ) {
				result.put( key, request.get( key ) );
			}
			else if ( request.get( TEMPORAL_PRESERVATION_POLICY ) != null ) {
				result.put( key, request.get( TEMPORAL_PRESERVATION_POLICY ) );
			}
		}
		return Map.copyOf( result );
	}

	public static void validateFactory(MetadataImplementor metadata, Map<?, ?> request) {
		final var mappingOptions = metadata.getMappingResolutionOptions();
		final var temporal = mappingOptions.getTemporalPreservationSettings();
		final var conflict = conflictingFlag( temporal, request );
		if ( conflict != null ) {
			throw new MappingException( "Temporal setting '" + conflict + "' requested as '" + request.get( conflict )
					+ "' conflicts with the resolved mapping flags " + temporal
					+ "; use matching settings or rebuild the mapping from sources" );
		}
		if ( temporal.preservationEnabled() ) {
			TemporalPolicySettings.validate( request );
			final var analysis = TemporalMappingAnalysis.from( metadata );
			analysis.validate();
			final var candidate = policySettings( mappingOptions.getMappingSettings(), request );
			for ( var policy : analysis.policies( mappingOptions.getMappingSettings() ) ) {
				final var requested = TemporalPolicyResolver.resolve( policy.member(), policy.javaClass(), candidate, policy.role() );
				if ( requested.policy() != policy.selection().policy() ) {
					throw new MappingException( "Temporal policy " + requested.policy() + " conflicts with mapping '"
							+ policy.role() + "', whose " + policy.selection().policy() + " policy was selected by "
							+ policy.selection().source() + "; use matching settings or rebuild the mapping from sources" );
				}
			}
		}
	}

	public static int preferredInstantJdbcType(
			Map<String, Object> settings,
			TemporalPreservationSettings temporal,
			Dialect dialect
	) {
		final int preferred = ConfigurationHelper.getPreferredSqlTypeCodeForInstant( new ConfigurationServiceImpl( settings ) );
		return preferred == SqlTypes.INSTANT
				&& !TemporalPreservationSettings.javaTimeJdbcTypeSupport( dialect, temporal.preservationEnabled() ).supports( Instant.class )
				? SqlTypes.TIMESTAMP_UTC : preferred;
	}
}

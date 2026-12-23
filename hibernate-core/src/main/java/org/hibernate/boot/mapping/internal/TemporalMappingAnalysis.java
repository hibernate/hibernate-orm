package org.hibernate.boot.mapping.internal;

import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.annotations.TemporalPreservationPolicy;
import org.hibernate.annotations.TimeZoneRepresentation;
import org.hibernate.annotations.TimeZoneStorage;
import org.hibernate.annotations.TimeZoneStorageType;
import org.hibernate.boot.model.internal.TemporalPolicyResolver;
import org.hibernate.boot.model.internal.TimeZoneStorageHelper;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.type.spi.TemporalPreservation.Part;
import org.hibernate.mapping.AggregateColumn;
import org.hibernate.mapping.Any;
import org.hibernate.mapping.AppliedMappingPart;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.IdentifierCollection;
import org.hibernate.mapping.IndexedCollection;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Value;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.converter.internal.TimeZoneAdjustmentConverter;
import org.hibernate.type.descriptor.converter.spi.JpaAttributeConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.ZoneIdJavaType;
import org.hibernate.type.descriptor.java.ZoneOffsetJavaType;
import org.hibernate.type.descriptor.jdbc.IntegerJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.hibernate.type.descriptor.jdbc.internal.TemporalPreservationGuard;
import org.hibernate.type.internal.SharedGenericBasicType;
import org.hibernate.type.internal.TemporalPolicySettings;
import org.hibernate.usertype.internal.AbstractTimeZoneStorageCompositeUserType;
import org.hibernate.usertype.internal.OffsetDateTimeCompositeUserType;
import org.hibernate.usertype.internal.OffsetDateTimeOffsetCompositeUserType;
import org.hibernate.usertype.internal.OffsetTimeCompositeUserType;
import org.hibernate.usertype.internal.OffsetTimeOffsetCompositeUserType;
import org.hibernate.usertype.internal.ZonedDateTimeCompositeUserType;
import org.hibernate.usertype.internal.ZonedDateTimeZoneIdCompositeUserType;

import static java.util.Collections.newSetFromMap;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION;
import static org.hibernate.cfg.MappingSettings.TEMPORAL_PRESERVATION_POLICY;
import static org.hibernate.cfg.MappingSettings.TIMEZONE_DEFAULT_STORAGE;

/// Completed temporal mapping occurrences with their bound sources and storage context.
/// Qualification and archive compatibility share these facts; runtime guards remain separate.
///
/// @since 9.0
/// @author Steve Ebersole
@Internal
public final class TemporalMappingAnalysis {
	private static final Map<String, Class<?>> TIME_ZONE_COLUMN_TYPES = Map.of(
			OffsetDateTimeCompositeUserType.class.getName(), OffsetDateTime.class,
			OffsetDateTimeOffsetCompositeUserType.class.getName(), OffsetDateTime.class,
			ZonedDateTimeCompositeUserType.class.getName(), ZonedDateTime.class,
			ZonedDateTimeZoneIdCompositeUserType.class.getName(), ZonedDateTime.class,
			OffsetTimeCompositeUserType.class.getName(), OffsetTime.class,
			OffsetTimeOffsetCompositeUserType.class.getName(), OffsetTime.class
	);


	private final Dialect dialect;
	private final Map<?, ?> settings;
	private final List<Occurrence> occurrences = new ArrayList<>();
	private final List<Declaration> declarations = new ArrayList<>();
	private final Map<Value, Set<MemberDetails>> visited = new IdentityHashMap<>();
	private final Set<BasicValue> covered = newSetFromMap( new IdentityHashMap<>() );

	private TemporalMappingAnalysis(MetadataImplementor metadata) {
		dialect = metadata.getDatabase().getDialect();
		settings = metadata.getMappingResolutionOptions().getMappingSettings();
	}

	private record Occurrence(
			Value value,
			String role,
			MemberDetails member,
			boolean aggregated
	) {
	}

	private record Declaration(Value value, String role, MemberDetails member) {
	}

	public record Policy(
			MemberDetails member,
			Class<?> javaClass,
			String role,
			TemporalPolicySettings.Selection selection
	) {
	}

	public static TemporalMappingAnalysis from(MetadataImplementor metadata) {
		final var storage = PersistentValueGraph.from( metadata );
		final var analysis = new TemporalMappingAnalysis( metadata );
		for ( var entity : metadata.getEntityBindings() ) {
			final var name = entity.getEntityName();
			final var identifier = entity.getIdentifierProperty();
			if ( identifier != null && identifier.getMemberDetails() != null ) {
				analysis.declarations.add( new Declaration( entity.getIdentifier(), name + ".<id>", identifier.getMemberDetails() ) );
			}
			analysis.collect( entity.getIdentifier(), name + ".<id>", identifier == null ? null : identifier.getMemberDetails(), false );
			analysis.collect( entity.getIdentifierMapper(), name + ".<id>", null, false );
			analysis.collectProperty( entity.getVersion(), name, false );
			entity.getPropertyClosure().forEach( property -> analysis.collectProperty( property, name, false ) );
			entity.getJoinClosure().forEach( join -> join.getProperties().forEach(
					property -> analysis.collectProperty( property, name, false )
			) );
		}
		metadata.getCollectionBindings().forEach( collection -> analysis.collect(
				collection, collection.getRole(), null, false
		) );
		for ( var location : storage ) {
			final var value = location.value();
			if ( analysis.covered.add( value ) ) {
				if ( value.getMemberDetails() != null ) {
					analysis.declarations.add( new Declaration(
							value, location.primaryRole().getFullPath(), value.getMemberDetails()
					) );
				}
				analysis.occurrences.add( new Occurrence(
						value, location.primaryRole().getFullPath(), value.getMemberDetails(), value.getAggregateColumn() != null
				) );
			}
		}
		return analysis;
	}

	public void validate() {
		TemporalPolicySettings.validate( settings );
		for ( var declaration : declarations ) {
			checkDeclarations( declaration.value(), declaration.role(), declaration.member() );
		}
		for ( var occurrence : occurrences ) {
			if ( occurrence.value() instanceof BasicValue basic ) {
				validateBasicValue( basic, occurrence.role(), occurrence.aggregated(), occurrence.member() );
			}
			else if ( occurrence.value() instanceof Component component ) {
				if ( occurrence.aggregated() ) {
					throw new MappingException( "Mapping '" + occurrence.role() + "' is not supported: with '"
							+ TEMPORAL_PRESERVATION + "' enabled, Java Time values within an embeddable aggregated into a single column are not supported" );
				}
				validateOffsetColumn( component, occurrence.role(), occurrence.member() );
			}
		}
	}

	public List<Policy> policies(Map<?, ?> policySettings) {
		final var policies = new ArrayList<Policy>();
		for ( var occurrence : occurrences ) {
			final var javaClass = occurrence.value() instanceof Component component
					? TIME_ZONE_COLUMN_TYPES.get( component.getTypeName() )
					: storedMapping( (BasicValue) occurrence.value() ).getJdbcJavaType().getJavaTypeClass();
			if ( TemporalPolicySettings.appliesTo( javaClass ) ) {
				final var role = occurrence.value() instanceof AppliedMappingPart part && part.getMappingRole() != null
						? part.getMappingRole().getFullPath() : occurrence.role();
				policies.add( new Policy(
						occurrence.member(), javaClass, role,
						TemporalPolicyResolver.resolve( occurrence.member(), javaClass, policySettings, role )
				) );
			}
		}
		policies.sort( Comparator.comparing( Policy::role ).thenComparing( policy -> policy.javaClass().getName() ) );
		return List.copyOf( policies );
	}

	private void collectProperty(Property property, String owner, boolean aggregated) {
		if ( property != null && !( property.isGeneric() && property.getMappingRole() == null ) ) {
			final var role = owner + "." + property.getName();
			if ( property.getMemberDetails() != null ) {
				declarations.add( new Declaration( property.getValue(), role, property.getMemberDetails() ) );
			}
			collect( property.getValue(), role, property.getMemberDetails(), aggregated );
		}
	}

	private void collect(Value value, String role, MemberDetails member, boolean aggregated) {
		if ( value == null ) {
			return;
		}
		if ( member == null && value instanceof BasicValue basic ) {
			member = basic.getMemberDetails();
		}
		if ( !visited.computeIfAbsent( value, ignored -> newSetFromMap( new IdentityHashMap<>() ) ).add( member ) ) {
			return;
		}
		if ( value instanceof BasicValue basic ) {
			covered.add( basic );
			final var elements = aggregateOfElements( basic );
			if ( elements == null ) {
				occurrences.add( new Occurrence( basic, role, member, aggregated ) );
			}
			else {
				elements.getProperties().forEach( property -> collectProperty( property, role + ".<element>", true ) );
			}
		}
		else if ( value instanceof Component component ) {
			if ( isStoredInTwoColumns( component ) ) {
				occurrences.add( new Occurrence( component, role, member, aggregated ) );
				component.getProperties().forEach( property -> {
					if ( property.getValue() instanceof BasicValue basic ) {
						covered.add( basic );
					}
				} );
				return;
			}
			final var aggregate = component.getAggregateColumn();
			final var code = aggregate == null ? null : aggregate.getSqlTypeCode();
			final var memberRole = code != null && switch ( code ) {
				case SqlTypes.JSON_ARRAY, SqlTypes.XML_ARRAY, SqlTypes.STRUCT_ARRAY, SqlTypes.STRUCT_TABLE -> true;
				default -> false;
			} ? role + ".<element>" : role;
			component.getProperties().forEach( property -> collectProperty( property, memberRole, aggregated || aggregate != null ) );
			collect( component.getDiscriminator(), role + ".<discriminator>", null, aggregated || aggregate != null );
		}
		else if ( value instanceof Collection collection ) {
			collect( collection.getKey(), role + ".<key>", null, false );
			collect( collection.getElement(), role + ".<element>", sourceOf( collection.getElement(), member ), false );
			if ( collection instanceof IndexedCollection indexed ) {
				collect( indexed.getIndex(), role + ".<index>", sourceOf( indexed.getIndex(), member ), false );
			}
			if ( collection instanceof IdentifierCollection identified ) {
				collect( identified.getIdentifier(), role + ".<collection-id>", null, false );
			}
		}
		else if ( value instanceof Any any ) {
			collect( any.getDiscriminatorDescriptor(), role + ".<discriminator>", null, aggregated );
			collect( any.getKeyDescriptor(), role + ".<key>", null, aggregated );
		}
	}

	private static MemberDetails sourceOf(Value value, MemberDetails fallback) {
		return value instanceof BasicValue basic && basic.getMemberDetails() != null
				? basic.getMemberDetails() : fallback;
	}

	private static JdbcMapping storedMapping(BasicValue value) {
		final Set<BasicValue> declarations = newSetFromMap( new IdentityHashMap<>() );
		while ( value.getRelationalDeclaration() != null ) {
			if ( !declarations.add( value ) ) {
				throw new MappingException( "Cyclic canonical relational declaration at '" + value.getMappingRole() + "'" );
			}
			value = value.getRelationalDeclaration();
		}
		var mapping = value.requireResolution().getJdbcMapping();
		while ( mapping instanceof SharedGenericBasicType<?> shared ) {
			mapping = shared.getStorageMapping();
		}
		return mapping;
	}

	/// Reject a declaration on the field or property which is not applied to its value.
	private static void checkDeclarations(Value value, String role, MemberDetails member) {
		if ( !acceptsDeclarations( value ) ) {
			rejectDeclarations( member, role );
		}
		if ( member != null
				&& TimeZoneStorageHelper.declaresTimeZoneAdjustment( member )
				&& !isAdjusted( value )
				// which has a message of its own
				&& !( value instanceof Component component && isStoredInTwoColumns( component ) ) ) {
			throw new MappingException(
					"Mapping '" + role + "' is not supported: with '" + TEMPORAL_PRESERVATION + "' enabled,"
					+ " @TimeZoneAdjustment applies only to an OffsetTime, OffsetDateTime or ZonedDateTime stored in a"
					+ " single column, which is not an identifier or version and has no converter or custom"
					+ " type, which this is not"
			);
		}
	}

	private static boolean isStoredInTwoColumns(Component component) {
		return component.getTypeName() != null && TIME_ZONE_COLUMN_TYPES.containsKey( component.getTypeName() );
	}

	/// The embeddable whose instances are the elements of the value, when the
	/// value is an array or collection of embeddables aggregated into a single
	/// column, and `null` otherwise.
	private static Component aggregateOfElements(BasicValue basicValue) {
		for ( var selectable : basicValue.getSelectables() ) {
			if ( selectable instanceof AggregateColumn aggregateColumn ) {
				return aggregateColumn.getComponent();
			}
		}
		return null;
	}

	/// Whether a `@TemporalPreservationPolicy` or `@TimeZoneRepresentation`
	/// on the attribute which has the value means anything: the value, or
	/// each element or key of it, is an `OffsetDateTime` or `ZonedDateTime`.
	private static boolean acceptsDeclarations(Value value) {
		if ( value instanceof BasicValue basicValue ) {
			return aggregateOfElements( basicValue ) == null
				&& TemporalPolicySettings.appliesTo( storedMapping( basicValue ).getJdbcJavaType().getJavaTypeClass() );
		}
		else if ( value instanceof Component component ) {
			return isStoredInTwoColumns( component );
		}
		else if ( value instanceof Collection collection ) {
			return acceptsDeclarations( collection.getElement() )
				|| collection instanceof IndexedCollection indexed && acceptsDeclarations( indexed.getIndex() );
		}
		else {
			return false;
		}
	}

	/// Whether the zone declared with `@TimeZoneAdjustment` is applied to the
	/// value, or to each element of it.
	private static boolean isAdjusted(Value value) {
		if ( value instanceof BasicValue basicValue ) {
			final var converter = basicValue.getJpaAttributeConverterDescriptor();
			if ( converter != null
					&& TimeZoneAdjustmentConverter.class.isAssignableFrom( converter.getAttributeConverterClass() ) ) {
				return true;
			}
			// Archives rebuild runtime resolutions without retaining boot converter descriptors.
			final var storage = storedMapping( basicValue );
			return storage.getValueConverter() instanceof JpaAttributeConverter<?, ?> jpa
					&& jpa.getConverterBean().getBeanInstance() instanceof TimeZoneAdjustmentConverter<?>;
		}
		else {
			return value instanceof Collection collection && isAdjusted( collection.getElement() );
		}
	}

	/// A declaration on a field or property which it does not apply to would
	/// be ignored, leaving the author to believe it had been honored.
	private static void rejectDeclarations(MemberDetails member, String role) {
		if ( member == null ) {
			return;
		}
		final String declared;
		if ( TemporalPolicyResolver.declaresPolicy( member ) ) {
			declared = "@TemporalPreservationPolicy";
		}
		else if ( member.hasDirectAnnotationUsage( TimeZoneRepresentation.class ) ) {
			declared = "@TimeZoneRepresentation";
		}
		else {
			return;
		}
		throw new MappingException(
				"Mapping '" + role + "' is not supported: with '" + TEMPORAL_PRESERVATION + "' enabled, "
				+ declared + " applies only to a value stored as an OffsetTime, OffsetDateTime or ZonedDateTime,"
				+ " which this is not"
		);
	}

	/// The value is stored as an instant in one column and, in a second, the
	/// offset of an `OffsetDateTime` in seconds or the identifier of the zone
	/// of a `ZonedDateTime`, by way of `@TimeZoneRepresentation`. An
	/// `OffsetTime` is stored as its time of day at UTC and its offset in
	/// seconds. None of these loses anything. The first column is held to
	/// what the Dialect reports for an `Instant`, or for the time of an
	/// `OffsetTime`, stored that way.
	private void validateOffsetColumn(Component component, String role, MemberDetails member) {
		final Class<?> javaClass = TIME_ZONE_COLUMN_TYPES.get( component.getTypeName() );
		rejectTimeZoneStorage( member, role );
		final boolean zoneIdColumn = ZonedDateTimeZoneIdCompositeUserType.class.getName().equals( component.getTypeName() );
		final boolean timeOnly = javaClass == OffsetTime.class;
		final var instantValue = (BasicValue) component.getProperty(
				timeOnly
						? OffsetTimeCompositeUserType.LOCAL_TIME_NAME
						: AbstractTimeZoneStorageCompositeUserType.INSTANT_NAME
		).getValue();
		final var companionValue = (BasicValue) component.getProperty(
				zoneIdColumn
						? ZonedDateTimeZoneIdCompositeUserType.ZONE_ID_NAME
						: AbstractTimeZoneStorageCompositeUserType.ZONE_OFFSET_NAME
		).getValue();
		if ( !Arrays.equals( instantValue.getColumnInsertability(), companionValue.getColumnInsertability() )
				|| !Arrays.equals( instantValue.getColumnUpdateability(), companionValue.getColumnUpdateability() ) ) {
			throw new MappingException(
					"Mapping '" + role + "' is not supported: with '" + TEMPORAL_PRESERVATION
							+ "' enabled, the temporal and companion columns must have matching insertability and updatability"
			);
		}
		covered.add( instantValue );
		covered.add( companionValue );

		final var instantResolution = storedMapping( instantValue );
		// an OffsetTime in the first column is always at UTC, so only its time is required
		final String instantProblem = TemporalPreservationGuard.unsupportedReason(
				dialect,
				instantResolution.getJdbcJavaType(),
				instantResolution.getJdbcType(),
				Part.requiredOfNormalized( instantResolution.getJdbcJavaType().getJavaTypeClass() )
		);
		if ( instantProblem != null ) {
			throw new MappingException(
					"Mapping '" + role + "' of type '" + javaClass.getName()
					+ "' is not supported: for the column holding its "
					+ ( timeOnly ? "time at UTC, " : "instant, " ) + instantProblem
			);
		}
		requireChecked( role, instantResolution.getJdbcJavaType(), instantResolution.getJdbcType() );
		final var companionResolution = storedMapping( companionValue );
		final boolean companionAsExpected = zoneIdColumn
				? companionResolution.getJdbcJavaType().getClass() == ZoneIdJavaType.class
						&& companionResolution.getJdbcType().getClass() == VarcharJdbcType.class
				: companionResolution.getJdbcJavaType().getClass() == ZoneOffsetJavaType.class
						&& companionResolution.getJdbcType().getClass() == IntegerJdbcType.class;
		if ( !companionAsExpected ) {
			throw new MappingException(
					"Mapping '" + role + "' of type '" + javaClass.getName() + "' is not supported: with '"
					+ TEMPORAL_PRESERVATION + "' enabled, the column holding its "
					+ ( zoneIdColumn ? "zone must be a character column" : "offset must be an integer column" )
					+ ", which " + companionResolution.getJdbcType().getClass().getSimpleName()
					+ " has not been established to be"
			);
		}

		// an offset column does not hold the zone of a ZonedDateTime
		if ( member != null && TimeZoneStorageHelper.resolveTimeZoneAdjustment( member ) != null ) {
			throw new MappingException(
					"Mapping '" + role + "' of type '" + javaClass.getName() + "' is not supported: with '"
					+ TEMPORAL_PRESERVATION + "' enabled, a zone declared with @TimeZoneAdjustment cannot be"
					+ " combined with a second column, which stores the zone or offset of each value; remove"
					+ " @TimeZoneRepresentation(COLUMN), or cancel the declared zone with"
					+ " @TimeZoneAdjustment(TimeZoneAdjustment.NONE)"
			);
		}
		final var selection = TemporalPolicyResolver.resolve( member, javaClass, settings, role );
		if ( javaClass == ZonedDateTime.class
				&& !zoneIdColumn
				&& selection.policy() == TemporalPreservationPolicy.Type.VALUE ) {
			throw new MappingException(
					"Mapping '" + role + "' of type '" + javaClass.getName() + "' is not supported: with '"
					+ TEMPORAL_PRESERVATION + "' enabled, storing only the offset in a separate column is known"
					+ " to lose the ZONE_ID part of the value, which the VALUE policy selected by "
					+ selection.source() + " requires"
			);
		}
	}

	/// With temporal preservation enabled, where the offset is stored is
	/// selected with `@TimeZoneRepresentation`, and `@TimeZoneStorage`, which
	/// selects several things at once, is not accepted.
	private void rejectTimeZoneStorage(MemberDetails member, String role) {
		if ( member != null && member.hasDirectAnnotationUsage( TimeZoneStorage.class ) ) {
			throw new MappingException(
					"Mapping '" + role + "' is not supported: with '" + TEMPORAL_PRESERVATION
					+ "' enabled, @TimeZoneStorage is not supported; select where the offset is stored with"
					+ " @TimeZoneRepresentation, and what must be preserved with @TemporalPreservationPolicy"
			);
		}
		final Object defaultStorage = settings.get( TIMEZONE_DEFAULT_STORAGE );
		if ( defaultStorage != null
				&& !defaultStorage.toString().trim().equalsIgnoreCase( TimeZoneStorageType.DEFAULT.name() ) ) {
			throw new MappingException(
					"Mapping '" + role + "' is not supported: with '" + TEMPORAL_PRESERVATION
					+ "' enabled, setting '" + TIMEZONE_DEFAULT_STORAGE + "' is not supported; select where the"
					+ " offset is stored with @TimeZoneRepresentation, and what must be preserved with"
					+ " @TemporalPreservationPolicy or '" + TEMPORAL_PRESERVATION_POLICY + "'"
			);
		}
	}

	private void validateBasicValue(BasicValue basicValue, String role, boolean aggregated, MemberDetails member) {
		final var storage = storedMapping( basicValue );
		final var javaType = storage.getJdbcJavaType();
		if ( !TemporalPreservationGuard.appliesTo( javaType ) ) {
			return;
		}
		if ( aggregated ) {
			throw unsupported(
					role,
					javaType,
					"with '" + TEMPORAL_PRESERVATION + "' enabled, Java Time values within an embeddable"
						+ " aggregated into a single column are not supported"
			);
		}

		final Class<?> javaClass = javaType.getJavaTypeClass();
		final var jdbcType = storage.getJdbcType();
		if ( !TemporalPolicySettings.appliesTo( javaClass ) ) {
			final String problem = TemporalPreservationGuard.unsupportedReason( dialect, javaType, jdbcType );
			if ( problem != null ) {
				throw unsupported( role, javaType, problem );
			}
			requireChecked( role, javaType, jdbcType );
			return;
		}

		rejectTimeZoneStorage( member, role );

		// what an OffsetTime, OffsetDateTime or ZonedDateTime must preserve is a matter of policy
		final var selection = TemporalPolicyResolver.resolve( member, javaClass, settings, role );
		// with a zone declared by @TimeZoneAdjustment, the zone and offset are part of
		// the mapping, and a value which has another is rejected or converted when written
		final boolean adjusted = isAdjusted( basicValue );
		final boolean normalized = adjusted || selection.policy() == TemporalPreservationPolicy.Type.NORMALIZED;
		final String problem = TemporalPreservationGuard.unsupportedReason(
				dialect,
				javaType,
				jdbcType,
				normalized ? Part.requiredOfNormalized( javaClass ) : Part.requiredBy( javaClass )
		);
		if ( problem != null ) {
			final boolean normalizedWouldDo = !normalized && TemporalPreservationGuard.unsupportedReason(
					dialect,
					javaType,
					jdbcType,
					Part.requiredOfNormalized( javaClass )
			) == null;
			throw unsupported(
					role,
					javaType,
					problem + ", which "
						+ ( adjusted
								? "is required even with a zone declared by @TimeZoneAdjustment"
								: "the " + selection.policy() + " policy selected by " + selection.source()
									+ " requires" )
						+ ( normalizedWouldDo
								? "; the instant is preserved, so the mapping is supported with the NORMALIZED"
									+ " policy, selected with @TemporalPreservationPolicy or '"
									+ TEMPORAL_PRESERVATION_POLICY + "'"
								: "" )
			);
		}
		requireChecked( role, javaType, jdbcType );
	}

	/// A mapping is accepted only where its values are checked as they are
	/// bound and read, which a JDBC type with a binder or extractor of its
	/// own design may escape.
	private static void requireChecked(String role, JavaType<?> javaType, JdbcType jdbcType) {
		final String unchecked = TemporalPreservationGuard.uncheckedReason( javaType, jdbcType );
		if ( unchecked != null ) {
			throw unsupported( role, javaType, unchecked );
		}
	}

	private static MappingException unsupported(String role, JavaType<?> javaType, String problem) {
		return new MappingException(
				"Mapping '" + role + "' of type '" + javaType.getTypeName() + "' is not supported: " + problem
		);
	}
}

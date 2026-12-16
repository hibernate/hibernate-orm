package org.hibernate.boot.serial.internal;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.Nullable;

import org.hibernate.boot.mapping.internal.jpa.JpaStaticMetamodelInjectionSource;
import org.hibernate.boot.mapping.internal.materialize.FactoryScopedJsonResolution;
import org.hibernate.boot.mapping.internal.model.AppliedAttributeMapping;
import org.hibernate.boot.mapping.internal.model.BootBindingModel;
import org.hibernate.boot.mapping.internal.model.EntityIdentifierBinding;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.mapping.Column;
import org.hibernate.metamodel.internal.AttributeUsageHandoff;
import org.hibernate.metamodel.internal.EncryptedAttributeDeclaration;
import org.hibernate.metamodel.internal.FactoryScopedJsonRequirement;
import org.hibernate.metamodel.internal.RuntimeMappingHandoff;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;

import static org.hibernate.boot.mapping.spi.MappingRole.PartKind.IDENTIFIER;

/// Serializable, immutable runtime handoff frozen from role-indexed applied mappings.
///
/// This snapshot deliberately retains neither [BootBindingModel] nor mapping
/// object identities.  Restoration resolves and validates its roles against the
/// deserialized mapping graph.
///
/// @since 9.0
/// @author Steve Ebersole
public final class RuntimeMappingHandoffSnapshot implements RuntimeMappingHandoff, Serializable {
	@Serial
	private static final long serialVersionUID = 1L;

	private final Map<MappingRole, AttributeUsageHandoff> attributes;
	private final Set<MappingRole> embeddableRoles;
	private final Map<MappingRole, FactoryScopedJsonRequirement> factoryScopedJsonRequirements;
	private final JpaStaticMetamodelInjectionSource staticMetamodelInjectionSource;
	private final Map<MappingRole, EncryptedAttributeDeclaration> encryptionDeclarations;

	RuntimeMappingHandoffSnapshot(
			Map<MappingRole, AttributeUsageHandoff> attributes,
			Set<MappingRole> embeddableRoles,
			Map<MappingRole, FactoryScopedJsonRequirement> factoryScopedJsonRequirements,
			JpaStaticMetamodelInjectionSource staticMetamodelInjectionSource) {
		this( attributes, embeddableRoles, factoryScopedJsonRequirements, staticMetamodelInjectionSource, Map.of() );
	}

	RuntimeMappingHandoffSnapshot(
			Map<MappingRole, AttributeUsageHandoff> attributes,
			Set<MappingRole> embeddableRoles,
			Map<MappingRole, FactoryScopedJsonRequirement> factoryScopedJsonRequirements,
			JpaStaticMetamodelInjectionSource staticMetamodelInjectionSource,
			Map<MappingRole, EncryptedAttributeDeclaration> encryptionDeclarations) {
		this.encryptionDeclarations = Map.copyOf( encryptionDeclarations );
		this.attributes = Map.copyOf( new LinkedHashMap<>( attributes ) );
		this.embeddableRoles = Set.copyOf( embeddableRoles );
		this.factoryScopedJsonRequirements = Map.copyOf( factoryScopedJsonRequirements );
		this.staticMetamodelInjectionSource = staticMetamodelInjectionSource;
	}

	public static RuntimeMappingHandoffSnapshot from(
			BootBindingModel bootBindingModel,
			MetadataImplementor metadata) {
		final Map<MappingRole, AttributeUsageHandoff> attributes = new LinkedHashMap<>();
		for ( AppliedAttributeMapping appliedMapping : bootBindingModel.appliedAttributeMappings() ) {
			putUnique( attributes, appliedMapping.role(), from( appliedMapping ), "applied attribute" );
		}
		for ( EntityIdentifierBinding binding : bootBindingModel.entityIdentifierBindings() ) {
			indexIdentifier( attributes, binding );
		}
		final RuntimeMappingHandoffSnapshot result = new RuntimeMappingHandoffSnapshot(
				attributes,
				bootBindingModel.appliedEmbeddableMappings()
						.stream()
						.map( appliedMapping -> appliedMapping.role() )
						.collect( java.util.stream.Collectors.toUnmodifiableSet() ),
				collectJsonRequirements( MappingModelGraphIndex.from( metadata ) ),
				bootBindingModel.staticMetamodelInjectionSource(),
				collectEncryptionDeclarations( MappingModelGraphIndex.from( metadata ) )
		);
		return result.resolveAgainst( metadata );
	}

	public RuntimeMappingHandoffSnapshot resolveAgainst(MetadataImplementor metadata) {
		if ( encryptionDeclarations == null ) {
			throw new IllegalStateException( "Archived encryption declarations are missing; rebuild the metadata archive" );
		}
		final MappingModelGraphIndex graphIndex = MappingModelGraphIndex.from( metadata );
		for ( MappingRole role : attributes.keySet() ) {
			if ( graphIndex.property( role ) == null ) {
				throw new IllegalStateException(
						"Archived attribute handoff references missing mapping role '" + role + "'"
				);
			}
		}
		for ( MappingRole role : embeddableRoles ) {
			if ( graphIndex.component( role ) == null ) {
				throw new IllegalStateException(
						"Archived embeddable handoff references missing mapping role '" + role + "'"
				);
			}
		}
		final var rebuiltRequirements = collectJsonRequirements( graphIndex );
		if ( !factoryScopedJsonRequirements.equals( rebuiltRequirements ) ) {
			throw new IllegalStateException( "Archived factory-scoped JSON requirements do not match rebuilt mapping roles: stored "
					+ factoryScopedJsonRequirements + "; rebuilt " + rebuiltRequirements );
		}
		if ( !encryptionDeclarations.equals( collectEncryptionDeclarations( graphIndex ) ) ) {
			throw new IllegalStateException( "Archived encryption declarations do not match the completed mapping graph" );
		}
		return this;
	}

	@Override
	public Map<MappingRole, EncryptedAttributeDeclaration> encryptionDeclarations() {
		return encryptionDeclarations;
	}

	private static Map<MappingRole, EncryptedAttributeDeclaration> collectEncryptionDeclarations(MappingModelGraphIndex graphIndex) {
		final var declarations = new LinkedHashMap<MappingRole, EncryptedAttributeDeclaration>();
		graphIndex.basicValuesByRole().forEach( (role, values) -> {
			for ( var value : values ) {
				if ( value.getColumn() instanceof Column column
						&& column.getValueTransformer() instanceof EncryptionTransformer transformer ) {
					putUnique( declarations, role, transformer.declaration(), "encrypted application" );
				}
			}
		} );
		return Map.copyOf( declarations );
	}

	@Override
	public Map<MappingRole, FactoryScopedJsonRequirement> factoryScopedJsonRequirements() {
		return factoryScopedJsonRequirements;
	}

	private static Map<MappingRole, FactoryScopedJsonRequirement> collectJsonRequirements(MappingModelGraphIndex graphIndex) {
		final var requirements = new LinkedHashMap<MappingRole, FactoryScopedJsonRequirement>();
		graphIndex.basicValuesByRole().forEach( (role, values) -> {
			for ( var value : values ) {
				final var resolution = value.getResolution();
				if ( resolution == null ) {
					throw new IllegalStateException( "Runtime handoff requires a completed basic value resolution for mapping role '"
							+ role.getFullPath() + "'" );
				}
				if ( resolution instanceof FactoryScopedJsonResolution<?> json ) {
					putUnique( requirements, role, json.factoryScopedJsonRequirement(), "factory-scoped JSON requirement" );
				}
			}
		} );
		return Map.copyOf( requirements );
	}

	@Override
	public @Nullable AttributeUsageHandoff findAttribute(MappingRole role) {
		return role == null ? null : attributes.get( role );
	}

	@Override
	public JpaStaticMetamodelInjectionSource staticMetamodelInjectionSource() {
		return staticMetamodelInjectionSource;
	}

	private static AttributeUsageHandoff from(AppliedAttributeMapping mapping) {
		final var usage = mapping.usage();
		return new AttributeUsageHandoff(
				usage.member(),
				usage.declaration().member().getType(),
				usage.resolvedType()
		);
	}

	private static void indexIdentifier(
			Map<MappingRole, AttributeUsageHandoff> target,
			EntityIdentifierBinding binding) {
		final MappingRole identifierRole =
				MappingRole.entity( binding.owner().getEntityName() ).append( IDENTIFIER );
		final MemberDetails identifierMember = binding.identifierMember();
		if ( identifierMember != null ) {
			putUnique(
					target,
					identifierRole,
					identifierHandoff( binding, identifierMember ),
					"identifier attribute"
			);
		}
	}

	private static AttributeUsageHandoff identifierHandoff(
			EntityIdentifierBinding binding,
			MemberDetails member) {
		return new AttributeUsageHandoff(
				member,
				member.getType(),
				member.resolveRelativeType( binding.owner().getClassDetails() )
		);
	}

	private static <T> void putUnique(
			Map<MappingRole, T> target,
			MappingRole role,
			T value,
			String kind) {
		final T previous = target.putIfAbsent( role, value );
		if ( previous != null && !previous.equals( value ) ) {
			throw new IllegalStateException( "Duplicate " + kind + " mapping role '" + role + "'" );
		}
	}
}

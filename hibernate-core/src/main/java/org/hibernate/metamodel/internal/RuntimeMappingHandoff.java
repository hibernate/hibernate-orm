package org.hibernate.metamodel.internal;

import java.util.Map;

import org.hibernate.boot.mapping.internal.jpa.JpaStaticMetamodelInjectionSource;
import org.hibernate.boot.mapping.spi.MappingRole;

import jakarta.annotation.Nullable;

/// Finalized, data-only boot facts needed during runtime metamodel creation.
public interface RuntimeMappingHandoff {
	@Nullable AttributeUsageHandoff findAttribute(MappingRole role);

	Map<MappingRole, FactoryScopedJsonRequirement> factoryScopedJsonRequirements();

	Map<MappingRole, EncryptedAttributeDeclaration> encryptionDeclarations();

	JpaStaticMetamodelInjectionSource staticMetamodelInjectionSource();
}

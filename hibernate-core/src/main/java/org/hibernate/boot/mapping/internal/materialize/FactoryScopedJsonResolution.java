package org.hibernate.boot.mapping.internal.materialize;

import org.hibernate.boot.model.process.internal.InferredBasicValueResolution;
import org.hibernate.metamodel.internal.FactoryScopedJsonRequirement;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.BasicType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutabilityPlan;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;

/// A resolved JSON view carrying explicit factory capability requirements.
///
/// @author Steve Ebersole
public final class FactoryScopedJsonResolution<J> extends InferredBasicValueResolution<J, String> {
	private final FactoryScopedJsonRequirement requirement;

	public FactoryScopedJsonResolution(
			JdbcMapping jdbcMapping,
			JavaType<J> domain,
			JdbcType jdbcType,
			BasicType<J> legacyType,
			MutabilityPlan<J> mutability,
			String context
	) {
		super( jdbcMapping, domain, StringJavaType.INSTANCE, jdbcType, legacyType, mutability );
		requirement = new FactoryScopedJsonRequirement( context );
	}

	public FactoryScopedJsonRequirement factoryScopedJsonRequirement() {
		return requirement;
	}
}

package org.hibernate.sql.exec.internal;

import jakarta.annotation.Nonnull;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.EntityVersionMapping;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

/**
 * Parameter bind specification used for optimistic lock version seeding (from insert statements).
 *
 * @author Steve Ebersole
 */
public class VersionTypeSeedParameterSpecification extends SessionJdbcParameter {
	private final EntityVersionMapping versionMapping;

	/**
	 * Constructs a version seed parameter bind specification.
	 *
	 * @param versionMapping The version mapping.
	 */
	public VersionTypeSeedParameterSpecification(EntityVersionMapping versionMapping) {
		super( versionMapping );
		this.versionMapping = versionMapping;
	}

	public EntityVersionMapping getVersionMapping() {
		return versionMapping;
	}

	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		return versionMapping.getJavaType().seed(
				versionMapping.getLength(),
				versionMapping.getTemporalPrecision() != null
						? versionMapping.getTemporalPrecision()
						: versionMapping.getPrecision(),
				versionMapping.getScale(),
				session
		);
	}
}

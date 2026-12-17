/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.util.dtd;

import java.io.IOException;
import java.io.InputStream;

import org.hibernate.boot.ResourceStreamLocator;
import org.hibernate.boot.spi.AdditionalMappingContributions;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;

/**
 * Contributes {@code InternalEntity.orm.xml}, which declares an internal entity,
 * through {@link AdditionalMappingContributions#contributeBinding(InputStream)}.
 */
public class InternalEntityMappingContributor implements AdditionalMappingContributor {
	@Override
	public void contribute(
			AdditionalMappingContributions contributions,
			InFlightMetadataCollector metadata,
			ResourceStreamLocator resourceStreamLocator,
			MetadataBuildingContext buildingContext) {
		try (final InputStream stream = resourceStreamLocator.locateResourceStream(
				"org/hibernate/orm/test/util/dtd/InternalEntity.orm.xml" )) {
			contributions.contributeBinding( stream );
		}
		catch (IOException e) {
			throw new RuntimeException( e );
		}
	}
}

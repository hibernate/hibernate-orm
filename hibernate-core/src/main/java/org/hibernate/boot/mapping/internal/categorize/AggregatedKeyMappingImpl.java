package org.hibernate.boot.mapping.internal.categorize;

import org.hibernate.models.spi.ClassDetails;


/// Standard AggregatedKeyMapping impl
///
/// @since 9.0
/// @author Steve Ebersole
public record AggregatedKeyMappingImpl(AttributeMetadataImplementor attribute) implements AggregatedKeyMapping {
	@Override
	public ClassDetails getKeyType() {
		return attribute.getAttributeType().determineRawClass();
	}

	@Override
	public AttributeMetadataImplementor getAttribute() {
		return attribute;
	}
}

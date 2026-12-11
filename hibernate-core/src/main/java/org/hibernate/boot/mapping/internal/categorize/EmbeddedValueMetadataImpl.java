package org.hibernate.boot.mapping.internal.categorize;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.boot.mapping.spi.EmbeddedValueMetadata;
import org.hibernate.boot.mapping.spi.ValueNature;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.TypeDetails;

/// Standard [EmbeddedValueMetadataImpl] implementation.
///
/// @since 9.0
/// @author Steve Ebersole
public record EmbeddedValueMetadataImpl(
		TypeDetails type,
		EmbeddableUsageMetadataImpl embeddableUsage,
		List<EmbeddableUsageMetadataImpl> subtypeUsages) implements EmbeddedValueMetadata {
	public EmbeddedValueMetadataImpl {
		subtypeUsages = List.copyOf( subtypeUsages );
		checkSubtypeAttributes( embeddableUsage, subtypeUsages );
	}

	/// Every subtype of the embeddable is stored in the one embedded value, so
	/// an attribute name may be declared just once across all of them, sibling
	/// subtypes included.
	private static void checkSubtypeAttributes(
			EmbeddableUsageMetadataImpl embeddableUsage,
			List<EmbeddableUsageMetadataImpl> subtypeUsages) {
		if ( subtypeUsages.isEmpty() ) {
			return;
		}
		final Map<String, MemberDetails> declared = new HashMap<>();
		for ( var attribute : embeddableUsage.attributes() ) {
			declared.put( attribute.getName(), attribute.getMember() );
		}
		for ( var subtypeUsage : subtypeUsages ) {
			final String subtypeName = subtypeUsage.type().getClassDetails().getName();
			for ( var attribute : subtypeUsage.attributes() ) {
				final MemberDetails member = attribute.getMember();
				if ( member.getDeclaringType().getName().equals( subtypeName ) ) {
					final MemberDetails existing = declared.putIfAbsent( attribute.getName(), member );
					if ( existing != null
							&& existing != member
							&& !DuplicateAttributeValidator.overrides( member, existing ) ) {
						throw DuplicateAttributeValidator.duplicate(
								"Embeddable '" + embeddableUsage.type().getClassDetails().getName() + "'",
								attribute.getName(),
								existing,
								member
						);
					}
				}
			}
		}
	}

	public EmbeddedValueMetadataImpl(TypeDetails type, EmbeddableUsageMetadataImpl embeddableUsage) {
		this( type, embeddableUsage, List.of() );
	}

	@Override
	public TypeDetails getType() {
		return type;
	}

	@Override
	public ValueNature getNature() {
		return ValueNature.EMBEDDED;
	}

	@Override
	public EmbeddableUsageMetadataImpl getEmbeddableUsage() {
		return embeddableUsage;
	}

	@Override
	public List<EmbeddableUsageMetadataImpl> getSubtypeUsages() {
		return subtypeUsages;
	}
}

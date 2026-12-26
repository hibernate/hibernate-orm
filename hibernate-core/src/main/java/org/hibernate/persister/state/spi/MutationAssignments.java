package org.hibernate.persister.state.spi;

import java.util.BitSet;
import java.util.List;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;

/// The attributes assigned by a mutation query, before applying any state-management policy.
/// An assignment to an embedded member retains that member's mapping, while an assignment
/// to the whole embeddable retains the embedded attribute itself.
///
/// @since 8.1
@Incubating(since = "8.1")
public record MutationAssignments(List<AttributeMapping> attributes) {
	public static final MutationAssignments EMPTY = new MutationAssignments( List.of() );

	public MutationAssignments {
		attributes = List.copyOf( attributes );
	}

	/// The sorted, distinct positions of the containing entity attributes.
	public int[] attributeIndexes() {
		final var positions = new BitSet();
		for ( var assigned : attributes ) {
			var attribute = assigned;
			while ( attribute.getDeclaringType() instanceof EmbeddableMappingType embeddable
					&& embeddable.getEmbeddedValueMapping() instanceof AttributeMapping parent ) {
				attribute = parent;
			}
			if ( attribute.getStateArrayPosition() >= 0 ) {
				positions.set( attribute.getStateArrayPosition() );
			}
		}
		return positions.stream().toArray();
	}
}

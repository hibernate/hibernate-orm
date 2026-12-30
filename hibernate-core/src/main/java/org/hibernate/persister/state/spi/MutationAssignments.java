package org.hibernate.persister.state.spi;

import java.util.BitSet;
import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.metamodel.mapping.AttributeMapping;

/// The attributes assigned by a mutation query, before applying any state-management policy.
/// An assignment to an embedded member retains that member's mapping, while an assignment
/// to the whole embeddable retains the embedded attribute itself.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class MutationAssignments {
	public static final MutationAssignments EMPTY = new MutationAssignments( List.of(), new BitSet() );

	private final List<AttributeMapping> attributes;
	private final int[] indexes;

	public MutationAssignments(@Nonnull List<AttributeMapping> attributes, @Nonnull BitSet positions) {
		this.attributes = List.copyOf( attributes );
		indexes = positions.stream().toArray();
	}

	@Nonnull
	public List<AttributeMapping> attributes() {
		return attributes;
	}

	/// The sorted, distinct positions of the containing entity attributes.
	@Nonnull
	public int[] attributeIndexes() {
		return indexes.clone();
	}
}

package org.hibernate.binder;

import java.util.List;

import org.hibernate.Incubating;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.PersistentClass;

/// The completed mapping visible to an entity binder's late callback.
/// This context is valid only during that callback. Its mappings are mutable,
/// but source discovery and association target resolution are already complete.
///
/// @since 9.0
/// @author Steve Ebersole
@Incubating(since = "9.0")
public interface EntityMappingFinalizationContext {
	/// The same entity mapping supplied to the originating early callback.
	PersistentClass getPersistentClass();

	/// An unmodifiable snapshot of collections owned by this entity's root
	/// hierarchy, including descendant and embedded collections, sorted by role.
	/// The elements are the actual mutable mappings, not copies.
	List<Collection> getHierarchyCollections();
}

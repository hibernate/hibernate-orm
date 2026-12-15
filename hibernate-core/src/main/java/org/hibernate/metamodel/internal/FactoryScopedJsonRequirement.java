package org.hibernate.metamodel.internal;

import java.io.Serializable;

/// Immutable mapping data describing required factory-scoped JSON conversion.
///
/// @author Steve Ebersole
public record FactoryScopedJsonRequirement(String context) implements Serializable {
}

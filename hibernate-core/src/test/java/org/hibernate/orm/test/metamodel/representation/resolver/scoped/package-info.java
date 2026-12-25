/**
 * Every managed type in this package, including class-less ones mapped in documents of this package,
 * uses {@link org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver}.
 */
@ManagedTypeRepresentationResolver(RecordingResolver.class)
package org.hibernate.orm.test.metamodel.representation.resolver.scoped;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

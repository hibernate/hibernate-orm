/**
 * Every managed type in this package uses
 * {@link org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver} unless its class
 * or its own {@code mapping.xml} element declares another.
 */
@ManagedTypeRepresentationResolver(RecordingResolver.class)
package org.hibernate.orm.test.metamodel.representation.resolver.mixed;

import org.hibernate.annotations.ManagedTypeRepresentationResolver;
import org.hibernate.orm.test.metamodel.representation.resolver.RecordingResolver;

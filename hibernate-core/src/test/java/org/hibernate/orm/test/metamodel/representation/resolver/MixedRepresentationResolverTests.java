package org.hibernate.orm.test.metamodel.representation.resolver;

import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedClassEmbeddable;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedClassEntity;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedElementEmbeddable;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedElementEntity;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedPackageEmbeddable;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.MixedPackageEntity;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.plain.MixedRootEmbeddable;
import org.hibernate.orm.test.metamodel.representation.resolver.mixed.plain.MixedRootEntity;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/**
 * Annotations and {@code mapping.xml} together: the {@code <managed-type-representation-resolver/>} at the
 * root of the document is only a fallback behind the class and package declarations, while the one on an
 * {@code <entity>} or {@code <embeddable>} replaces the annotation on the class.
 */
@JiraKey("HHH-20967")
@DomainModel(
		annotatedClasses = {
				MixedClassEntity.class, MixedPackageEntity.class, MixedElementEntity.class, MixedRootEntity.class,
				MixedClassEmbeddable.class, MixedPackageEmbeddable.class, MixedElementEmbeddable.class,
				MixedRootEmbeddable.class
		},
		annotatedPackageNames = "org.hibernate.orm.test.metamodel.representation.resolver.mixed",
		xmlMappings = "org/hibernate/orm/test/metamodel/representation/resolver/mixed.orm.xml"
)
public class MixedRepresentationResolverTests {
	@Test
	public void classAnnotationWinsOverTheDocumentRoot(DomainModelScope scope) {
		assertThat( resolverOf( scope.getEntityBinding( MixedClassEntity.class ) ),
				equalTo( RecordingResolver.Closer.class ) );
		assertThat( resolverOf( embeddable( scope, MixedPackageEntity.class, "classPart" ) ),
				equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void packageAnnotationWinsOverTheDocumentRoot(DomainModelScope scope) {
		assertThat( resolverOf( scope.getEntityBinding( MixedPackageEntity.class ) ),
				equalTo( RecordingResolver.class ) );
		assertThat( resolverOf( embeddable( scope, MixedPackageEntity.class, "packagePart" ) ),
				equalTo( RecordingResolver.class ) );
	}

	@Test
	public void entityElementReplacesTheClassAnnotation(DomainModelScope scope) {
		assertThat( resolverOf( scope.getEntityBinding( MixedElementEntity.class ) ),
				equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void embeddableElementReplacesTheClassAnnotation(DomainModelScope scope) {
		assertThat( resolverOf( embeddable( scope, MixedPackageEntity.class, "elementPart" ) ),
				equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void documentRootAppliesWhenNothingCloserIsDeclared(DomainModelScope scope) {
		assertThat( resolverOf( scope.getEntityBinding( MixedRootEntity.class ) ),
				equalTo( RecordingResolver.Root.class ) );
		assertThat( resolverOf( embeddable( scope, MixedRootEntity.class, "rootPart" ) ),
				equalTo( RecordingResolver.Root.class ) );
	}

	private static Class<?> resolverOf(PersistentClass entity) {
		return entity.getRepresentationResolver();
	}

	private static Class<?> resolverOf(Component embeddable) {
		return embeddable.getRepresentationResolver();
	}

	private static Component embeddable(DomainModelScope scope, Class<?> owner, String property) {
		return (Component) scope.getEntityBinding( owner ).getProperty( property ).getValue();
	}
}

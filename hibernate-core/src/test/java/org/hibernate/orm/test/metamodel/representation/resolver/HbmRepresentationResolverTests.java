package org.hibernate.orm.test.metamodel.representation.resolver;

import org.hibernate.mapping.Component;
import org.hibernate.orm.test.metamodel.representation.resolver.scoped.HbmEntity;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/**
 * A class mapped only in {@code hbm.xml} keeps its own declaration over its package's, and so does a
 * {@code <component/>} whose class is inferred from the owning property. A {@code <dynamic-component/>}
 * takes the package of its mapping document, like its owner.
 */
@JiraKey("HHH-20967")
@DomainModel(
		annotatedPackageNames = "org.hibernate.orm.test.metamodel.representation.resolver.scoped",
		xmlMappings = {
				"org/hibernate/orm/test/metamodel/representation/resolver/classes.hbm.xml",
				"org/hibernate/orm/test/metamodel/representation/resolver/dynamic-component.hbm.xml"
		}
)
public class HbmRepresentationResolverTests {
	@Test
	public void classDeclarationWinsForHbmOnlyEntity(DomainModelScope scope) {
		assertThat( scope.getEntityBinding( HbmEntity.class ).getRepresentationResolver(),
				equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void inferredComponentClassUsesItsOwnDeclaration(DomainModelScope scope) {
		final var part = (Component) scope.getEntityBinding( HbmEntity.class ).getProperty( "part" ).getValue();
		assertThat( part.getComponentClassName(), equalTo( HbmEntity.class.getPackageName() + ".HbmPart" ) );
		assertThat( part.getRepresentationResolver(), equalTo( RecordingResolver.Closer.class ) );
	}

	@Test
	public void dynamicComponentTakesThePackageOfItsDocument(DomainModelScope scope) {
		final var owner = scope.getDomainModel().getEntityBinding( "WithDynamicComponent" );
		final var extra = (Component) owner.getProperty( "extra" ).getValue();
		assertThat( owner.getRepresentationResolver(), equalTo( RecordingResolver.class ) );
		assertThat( extra.getRepresentationResolver(), equalTo( RecordingResolver.class ) );
	}
}

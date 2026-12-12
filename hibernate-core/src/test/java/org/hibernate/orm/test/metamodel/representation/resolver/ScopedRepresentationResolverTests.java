package org.hibernate.orm.test.metamodel.representation.resolver;

import org.hibernate.orm.test.metamodel.representation.resolver.scoped.ClassEntity;
import org.hibernate.orm.test.metamodel.representation.resolver.scoped.PackageEntity;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

/**
 * {@link org.hibernate.annotations.ManagedTypeRepresentationResolver}: the closest declaration wins, and
 * a class-less entity mapped in {@code hbm.xml} takes the package of its mapping document.
 */
@JiraKey("HHH-20967")
@DomainModel(
		annotatedClasses = { PackageEntity.class, ClassEntity.class },
		annotatedPackageNames = "org.hibernate.orm.test.metamodel.representation.resolver.scoped",
		xmlMappings = {
				"org/hibernate/orm/test/metamodel/representation/resolver/scoped.hbm.xml",
				"org/hibernate/orm/test/metamodel/representation/resolver/plain.hbm.xml"
		}
)
@SessionFactory
public class ScopedRepresentationResolverTests {
	@BeforeAll
	static void clear() {
		RecordingResolver.ENTITIES.clear();
	}

	@Test
	public void packageDeclarationAppliesToClassesInThePackage(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, hasItem( "RecordingResolver:PackageEntity" ) );
	}

	@Test
	public void classDeclarationWinsOverPackageDeclaration(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, hasItem( "Closer:ClassEntity" ) );
		assertThat( RecordingResolver.ENTITIES, not( hasItem( "RecordingResolver:ClassEntity" ) ) );
	}

	@Test
	public void classlessHbmEntityTakesThePackageOfItsDocument(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, hasItem( "RecordingResolver:InPackage" ) );
	}

	@Test
	public void classlessHbmEntityOutsideThePackageUsesTheStandardResolver(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, not( hasItem( "RecordingResolver:OutsidePackage" ) ) );
	}

	@Test
	public void delegatedTypesBehaveAsStandard(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( "InPackage", new java.util.HashMap<>( java.util.Map.of( "id", 1, "name", "a" ) ) );
		} );
		scope.inTransaction( session ->
				assertThat( session.createQuery( "select name from InPackage", String.class ).list(), hasItem( "a" ) ) );
	}
}

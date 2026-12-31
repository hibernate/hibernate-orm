package org.hibernate.orm.test.metamodel.representation.resolver;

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
 * {@code <managed-type-representation-resolver/>} in {@code mapping.xml}: at the root it applies to every
 * entity of the document; on an entity it wins over the root.
 */
@JiraKey("HHH-20967")
@DomainModel(xmlMappings = {
		"org/hibernate/orm/test/metamodel/representation/resolver/root.orm.xml",
		"org/hibernate/orm/test/metamodel/representation/resolver/own.orm.xml"
})
@SessionFactory
public class XmlRepresentationResolverTests {
	@BeforeAll
	static void clear() {
		RecordingResolver.ENTITIES.clear();
	}

	@Test
	public void rootElementAppliesToTheDocumentsEntities(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, hasItem( "RecordingResolver:XmlRootScoped" ) );
	}

	@Test
	public void entityElementWinsOverTheRoot(SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( RecordingResolver.ENTITIES, hasItem( "Closer:XmlOwn" ) );
		assertThat( RecordingResolver.ENTITIES, not( hasItem( "RecordingResolver:XmlOwn" ) ) );
	}
}

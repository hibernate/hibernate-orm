package org.hibernate.orm.test.serialization;

import java.io.Serializable;
import java.util.HashSet;
import java.util.Set;

import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-21555")
@DomainModel(annotatedClasses = EmbeddedIdCollectionSerializationTest.Doc.class)
@SessionFactory
class EmbeddedIdCollectionSerializationTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var doc = new Doc();
			doc.id = new DocId( 1, 2 );
			doc.tags.add( "a" );
			session.persist( doc );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void sessionWithCollectionOfEntityWithEmbeddedId(boolean initialized, SessionFactoryScope scope) {
		final byte[] serialized;
		try ( var session = scope.getSessionFactory().openSession() ) {
			final var doc = session.find( Doc.class, new DocId( 1, 2 ) );
			if ( initialized ) {
				Hibernate.initialize( doc.tags );
			}
			serialized = SerializationHelper.serialize( session );
		}
		try ( var session = (Session) SerializationHelper.deserialize( serialized ) ) {
			session.beginTransaction();
			final var doc = session.find( Doc.class, new DocId( 1, 2 ) );
			assertEquals( initialized, Hibernate.isInitialized( doc.tags ) );
			assertTrue( doc.tags.contains( "a" ) );
			doc.tags.add( "b" );
			session.getTransaction().commit();
		}
		scope.inTransaction( session ->
				assertEquals( Set.of( "a", "b" ), session.find( Doc.class, new DocId( 1, 2 ) ).tags ) );
	}

	@Embeddable
	record DocId(int a, int b) implements Serializable {
	}

	@Entity(name = "Doc")
	static class Doc implements Serializable {
		@EmbeddedId
		DocId id;
		@ElementCollection
		Set<String> tags = new HashSet<>();
	}
}

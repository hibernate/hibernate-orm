package org.hibernate.orm.test.any;

import org.hibernate.annotations.Any;
import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.persister.entity.EntityPersister;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database snapshot of an entity holds the discriminator and the key of an
 * {@link Any @Any} attribute, also when the attribute is in an embeddable.
 */
@DomainModel(
		annotatedClasses = {
				AnySnapshotTest.Person.class,
				AnySnapshotTest.Company.class,
				AnySnapshotTest.Doc.class,
				AnySnapshotTest.DocAny.class,
				AnySnapshotTest.Ref.class,
				AnySnapshotTest.RefAny.class
		}
)
@SessionFactory
@JiraKey("HHH-18233")
@JiraKey("HHH-21328")
public class AnySnapshotTest {

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	public void testPersistReferenceToDetachedEntityWithAny(SessionFactoryScope scope) {
		final Doc detached = scope.fromTransaction( session -> {
			final Person person = new Person( 1L );
			session.persist( person );
			final Doc doc = new Doc( 1L );
			doc.target = person;
			session.persist( doc );
			return doc;
		} );

		scope.inTransaction( session -> session.persist( new Ref( 1L, detached ) ) );

		scope.inTransaction( session -> {
			final Ref ref = session.find( Ref.class, 1L );
			assertThat( ref.doc.target ).isInstanceOf( Person.class );
		} );
	}

	@Test
	public void testPersistReferenceToDetachedEntityWithAnyInEmbeddable(SessionFactoryScope scope) {
		final DocAny detached = scope.fromTransaction( session -> {
			final Person person = new Person( 1L );
			session.persist( person );
			final DocAny doc = new DocAny( 1L );
			doc.meta = new AnyMeta();
			doc.meta.title = "t";
			doc.meta.target = person;
			session.persist( doc );
			return doc;
		} );

		scope.inTransaction( session -> session.persist( new RefAny( 1L, detached ) ) );

		scope.inTransaction( session -> {
			final RefAny ref = session.find( RefAny.class, 1L );
			assertThat( ref.doc.meta.title ).isEqualTo( "t" );
			assertThat( ref.doc.meta.target ).isInstanceOf( Person.class );
		} );
	}

	@Test
	public void testSnapshotOfAnyIsUsedToFindModifiedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person person = new Person( 1L );
			session.persist( person );
			session.persist( new Company( 1L ) );
			final Doc doc = new Doc( 1L );
			doc.target = person;
			session.persist( doc );
		} );

		scope.inTransaction( session -> {
			final EntityPersister persister =
					session.getFactory().getMappingMetamodel().getEntityDescriptor( Doc.class );
			final Object[] snapshot =
					session.getPersistenceContextInternal().getDatabaseSnapshot( 1L, persister );
			final int targetIndex = persister.findAttributeMapping( "target" ).getStateArrayPosition();

			final Doc doc = session.find( Doc.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( doc ), doc, session ) )
					.isNull();

			// same id, other entity
			doc.target = session.find( Company.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( doc ), doc, session ) )
					.containsExactly( targetIndex );
		} );
	}

	@Test
	public void testSnapshotOfAnyInEmbeddableIsUsedToFindModifiedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final Person person = new Person( 1L );
			session.persist( person );
			session.persist( new Person( 2L ) );
			final DocAny doc = new DocAny( 1L );
			doc.meta = new AnyMeta();
			doc.meta.title = "t";
			doc.meta.target = person;
			session.persist( doc );
		} );

		scope.inTransaction( session -> {
			final EntityPersister persister =
					session.getFactory().getMappingMetamodel().getEntityDescriptor( DocAny.class );
			final Object[] snapshot =
					session.getPersistenceContextInternal().getDatabaseSnapshot( 1L, persister );
			final int metaIndex = persister.findAttributeMapping( "meta" ).getStateArrayPosition();

			final DocAny doc = session.find( DocAny.class, 1L );
			assertThat( persister.findModified( snapshot, persister.getValues( doc ), doc, session ) )
					.isNull();

			doc.meta.target = session.find( Person.class, 2L );
			assertThat( persister.findModified( snapshot, persister.getValues( doc ), doc, session ) )
					.containsExactly( metaIndex );
		} );
	}

	@Entity(name = "Person")
	@Table(name = "any_person")
	public static class Person {
		@Id
		Long id;

		public Person() {
		}

		public Person(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Company")
	@Table(name = "any_company")
	public static class Company {
		@Id
		Long id;

		public Company() {
		}

		public Company(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Doc")
	@Table(name = "any_doc")
	public static class Doc {
		@Id
		Long id;

		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@AnyDiscriminatorValue(discriminator = "C", entity = Company.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;

		public Doc() {
		}

		public Doc(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class AnyMeta {
		String title;

		@Any
		@AnyKeyJavaClass(Long.class)
		@AnyDiscriminatorValue(discriminator = "P", entity = Person.class)
		@Column(name = "target_type")
		@JoinColumn(name = "target_id")
		Object target;
	}

	@Entity(name = "DocAny")
	@Table(name = "any_doc_embedded")
	public static class DocAny {
		@Id
		Long id;

		@Embedded
		AnyMeta meta;

		public DocAny() {
		}

		public DocAny(Long id) {
			this.id = id;
		}
	}

	@Entity(name = "Ref")
	@Table(name = "any_ref")
	public static class Ref {
		@Id
		Long id;

		@ManyToOne
		Doc doc;

		public Ref() {
		}

		public Ref(Long id, Doc doc) {
			this.id = id;
			this.doc = doc;
		}
	}

	@Entity(name = "RefAny")
	@Table(name = "any_ref_embedded")
	public static class RefAny {
		@Id
		Long id;

		@ManyToOne
		DocAny doc;

		public RefAny() {
		}

		public RefAny(Long id, DocAny doc) {
			this.id = id;
			this.doc = doc;
		}
	}
}

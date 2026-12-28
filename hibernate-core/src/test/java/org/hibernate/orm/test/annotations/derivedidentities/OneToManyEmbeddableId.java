package org.hibernate.orm.test.annotations.derivedidentities;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import org.hibernate.Hibernate;
import org.hibernate.annotations.CompositeType;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.usertype.CompositeUserType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static jakarta.persistence.metamodel.Attribute.PersistentAttributeType.MANY_TO_ONE;
import static jakarta.persistence.metamodel.Attribute.PersistentAttributeType.ONE_TO_ONE;
import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-18702")
@DomainModel(
		annotatedClasses = {
				OneToManyEmbeddableId.Parent.class,
				OneToManyEmbeddableId.FirstChild.class,
				OneToManyEmbeddableId.SecondChild.class,
				OneToManyEmbeddableId.SiblingLink.class,
				OneToManyEmbeddableId.SiblingPair.class,
		}
)
@SessionFactory
@RequiresDialectFeature( feature = DialectFeatureChecks.SupportsNumericPrimaryKey.class )
public class OneToManyEmbeddableId {
	private static final BigDecimal FIRST_CHILD_CODE = new BigDecimal( 2 );
	private static final BigDecimal SIBLING_CODE = BigDecimal.valueOf( 3 );

	@BeforeAll
	public static void init(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					Parent parent = new Parent( BigDecimal.TEN, "Lio" );
					FirstChild firstChild = new FirstChild( parent, BigDecimal.ONE, FIRST_CHILD_CODE );
					SecondChild secondChild = new SecondChild( firstChild, BigDecimal.TEN, "Al" );
					firstChild.addChild( secondChild );
					firstChild.details.notes.add( "note" );
					final var sibling = new FirstChild( parent, BigDecimal.TEN, SIBLING_CODE );
					final var link = new SiblingLink();
					link.id = new SiblingLinkId( firstChild, sibling );
					final var pair = new SiblingPair();
					pair.id = new SiblingPairId( firstChild, sibling );
					session.persist( parent );
					session.persist( firstChild );
					session.persist( secondChild );
					session.persist( sibling );
					session.persist( link );
					session.persist( pair );
				}
		);
	}

	@AfterAll
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchAssignsUniqueKeyOnce(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createSelectionQuery(
					"from FirstChild f join fetch f.children",
					FirstChild.class
			).getSingleResult();
			assertThat( parent.codeAssignments ).isOne();
			assertThat( parent.getCode() ).isEqualByComparingTo( FIRST_CHILD_CODE );
			assertThat( parent.getChildren().get( 0 ).id.firstChild ).isSameAs( parent );
			assertThat( parent.details.notes ).containsExactly( "note" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchReusesReferenceByCode(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var reference = new FirstChild();
			reference.code = FIRST_CHILD_CODE;
			final var child = session.getReference( SecondChild.class, new SecondChildId( BigDecimal.TEN, reference ) );
			final var parent = session.createSelectionQuery(
					"from FirstChild f join fetch f.children",
					FirstChild.class
			).getSingleResult();
			assertThat( parent.getChildren().get( 0 ) ).isSameAs( child );
			assertThat( parent.codeAssignments ).isOne();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchCollectionInsideEmbeddable(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = session.createSelectionQuery(
					"from FirstChild f join fetch f.children join fetch f.details.notes",
					FirstChild.class
			).getSingleResult();
			assertThat( Hibernate.isInitialized( parent.details.notes ) ).isTrue();
			assertThat( parent.details.notes ).containsExactly( "note" );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchReusesSelectedUniqueKeyTarget(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var row = session.createSelectionQuery(
					"select f, s from FirstChild f join f.children s join fetch s.id.firstChild",
					Object[].class
			).getSingleResult();
			final var parent = (FirstChild) row[0];
			final var child = (SecondChild) row[1];
			assertThat( child.id.firstChild ).isSameAs( parent );
			assertThat( parent.getCode() ).isEqualByComparingTo( FIRST_CHILD_CODE );
			assertThat( parent.codeAssignments ).isOne();
			assertThat( session.find( SecondChild.class, child.id ) ).isSameAs( child );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void joinFetchBothUniqueKeyTargets(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var link = session.createSelectionQuery(
					"from SiblingLink l join fetch l.id.source join fetch l.id.target",
					SiblingLink.class
			).getSingleResult();
			assertThat( link.id.source().getCode() ).isEqualByComparingTo( FIRST_CHILD_CODE );
			assertThat( link.id.target().getCode() ).isEqualByComparingTo( SIBLING_CODE );
			assertThat( link.id.source().codeAssignments ).isOne();
			assertThat( link.id.target().codeAssignments ).isOne();
			assertThat( session.find( SiblingLink.class, link.id ) ).isSameAs( link );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void compositeUserTypeDefinesIdentifierEquality(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var pair = session.createSelectionQuery(
					"from SiblingPair p join fetch p.id.source join fetch p.id.target",
					SiblingPair.class
			).getSingleResult();
			// The custom type treats the pair as unordered.
			final var reversed = new SiblingPairId( pair.id.target(), pair.id.source() );
			assertThat( reversed ).isNotEqualTo( pair.id );
			assertThat( session.find( SiblingPair.class, reversed ) ).isSameAs( pair );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void compositeUserTypeManyToOne(SessionFactoryScope scope) {
		final var type = scope.getSessionFactory().getMetamodel().embeddable( SiblingPairId.class );
		final var source = type.getSingularAttribute( "source", FirstChild.class );
		assertThat( source.getPersistentAttributeType() ).isEqualTo( MANY_TO_ONE );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void compositeUserTypeOneToOne(SessionFactoryScope scope) {
		final var type = scope.getSessionFactory().getMetamodel().embeddable( SiblingPairId.class );
		final var target = type.getSingularAttribute( "target", FirstChild.class );
		assertThat( target.getPersistentAttributeType() ).isEqualTo( ONE_TO_ONE );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void referenceByTwoUniqueKeys(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var source = new FirstChild();
			source.code = FIRST_CHILD_CODE;
			final var target = new FirstChild();
			target.code = SIBLING_CODE;
			final var id = new SiblingLinkId( source, target );
			final var reference = session.getReference( SiblingLink.class, id );
			final var managed = session.createSelectionQuery(
					"from FirstChild f where f.code = :code",
					FirstChild.class
			).setParameter( "code", FIRST_CHILD_CODE ).getSingleResult();
			final var mixedId = new SiblingLinkId( managed, target );
			assertThat( session.getReference( SiblingLink.class, mixedId ) ).isSameAs( reference );
			assertThat( Hibernate.isInitialized( reference ) ).isFalse();
			final var link = session.createSelectionQuery(
					"from SiblingLink l join fetch l.id.source join fetch l.id.target",
					SiblingLink.class
			).getSingleResult();
			assertThat( link ).isSameAs( reference );
			assertThat( session.find( SiblingLink.class, id ) ).isSameAs( link );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void bothForeignKeysContributeToHashCode(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var impl = session.unwrap( SessionImplementor.class );
			final var descriptor = impl.getFactory().getMappingMetamodel().getEntityDescriptor( SiblingLink.class );
			final var source = new FirstChild();
			source.code = FIRST_CHILD_CODE;
			final var target = new FirstChild();
			target.code = SIBLING_CODE;
			final var key = impl.generateEntityKey( new SiblingLinkId( source, target ), descriptor );
			final var otherSource = impl.generateEntityKey( new SiblingLinkId( target, target ), descriptor );
			final var otherTarget = impl.generateEntityKey( new SiblingLinkId( source, source ), descriptor );
			assertThat( key.hashCode() ).isNotEqualTo( otherSource.hashCode() ).isNotEqualTo( otherTarget.hashCode() );
		} );
	}

	@Test
	public void propertyNavigationTest(SessionFactoryScope scope) {
		scope.inTransaction(
				session -> {
					FirstChild firstChild = session.createQuery(
									"select f from FirstChild f where f.code = :code", FirstChild.class )
							.setParameter( "code", FIRST_CHILD_CODE ).getSingleResult();

					assertThat( firstChild ).isNotNull();

					assertThat( firstChild.getChildren() ).hasSize( 1 );
				}
		);

	}

	@Entity(name = "TestEntity")
	public static class Parent {
		@Id
		private BigDecimal id;

		private String name;

		public Parent() {
		}

		public Parent(BigDecimal id, String name) {
			this.id = id;
			this.name = name;
		}

		@OneToMany(mappedBy = "id.parent")
		private List<FirstChild> children = new ArrayList<>();

		void addChild(FirstChild firstChild) {
			children.add( firstChild );
		}
	}

	@Embeddable
	public static class Details {
		@ElementCollection
		private Set<String> notes = new HashSet<>();
	}

	@Entity(name = "FirstChild")
	public static class FirstChild {
		@EmbeddedId
		private FirstChildId id;

		@Embedded
		private Details details = new Details();

		private transient BigDecimal code;
		private transient int codeAssignments;

		@Access(AccessType.PROPERTY)
		@Column(name = "FIRST_CHILD_CODE")
		public BigDecimal getCode() {
			return code;
		}

		public void setCode(BigDecimal code) {
			this.code = code;
			codeAssignments++;
		}

		@OneToMany(mappedBy = "id.firstChild")
		private List<SecondChild> children = new ArrayList<>();

		public FirstChildId getId() {
			return id;
		}

		public FirstChild() {
		}

		public FirstChild(Parent parent, BigDecimal bigDecimalNum, BigDecimal code) {
			this.id = new FirstChildId( bigDecimalNum, parent );
			parent.addChild( this );
			this.code = code;
		}

		public List<SecondChild> getChildren() {
			return children;
		}

		void addChild(SecondChild child) {
			children.add( child );
		}
	}

	@Embeddable
	public static class FirstChildId {
		private BigDecimal bigDecimalNum;

		@ManyToOne()
		private Parent parent;

		public FirstChildId() {
		}

		public FirstChildId(BigDecimal bigDecimalNum, Parent parent) {
			this.bigDecimalNum = bigDecimalNum;
			this.parent = parent;
		}
	}

	@Entity(name = "SiblingLink")
	static class SiblingLink {
		@EmbeddedId
		SiblingLinkId id;
	}

	@Entity(name = "SiblingPair")
	static class SiblingPair {
		@EmbeddedId
		@CompositeType(SiblingPairType.class)
		SiblingPairId id;
	}

	@Embeddable
	record SiblingPairId(
			@ManyToOne
			@JoinColumn(name = "source_code", referencedColumnName = "FIRST_CHILD_CODE")
			FirstChild source,
			@OneToOne
			@JoinColumn(name = "target_code", referencedColumnName = "FIRST_CHILD_CODE")
			FirstChild target
	) implements Serializable {}

	public static class SiblingPairType implements CompositeUserType<SiblingPairId> {
		@Override
		public Class<?> embeddable() {
			return SiblingPairId.class;
		}

		@Override
		public Class<SiblingPairId> returnedClass() {
			return SiblingPairId.class;
		}

		@Override
		public Object getPropertyValue(SiblingPairId id, int property) {
			return property == 0 ? id.source() : id.target();
		}

		@Override
		public SiblingPairId instantiate(ValueAccess values) {
			return new SiblingPairId(
					values.getValue( 0, FirstChild.class ),
					values.getValue( 1, FirstChild.class )
			);
		}

		@Override
		public boolean equals(SiblingPairId x, SiblingPairId y) {
			return Objects.equals( x, y )
				|| x != null && y != null
					&& x.source() == y.target()
					&& x.target() == y.source();
		}

		@Override
		public int hashCode(SiblingPairId id) {
			return id.source().hashCode() + id.target().hashCode();
		}

		@Override
		public boolean isMutable() {
			return false;
		}

		@Override
		public SiblingPairId deepCopy(SiblingPairId value) {
			return value;
		}

		@Override
		public Serializable disassemble(SiblingPairId value) {
			return value;
		}

		@Override
		public SiblingPairId assemble(Serializable cached, Object owner) {
			return (SiblingPairId) cached;
		}

		@Override
		public SiblingPairId replace(SiblingPairId detached, SiblingPairId managed, Object owner) {
			return detached;
		}
	}

	@Embeddable
	record SiblingLinkId(
			@ManyToOne
			@JoinColumn(name = "source_code", referencedColumnName = "FIRST_CHILD_CODE")
			FirstChild source,
			@ManyToOne
			@JoinColumn(name = "target_code", referencedColumnName = "FIRST_CHILD_CODE")
			FirstChild target
	) implements Serializable {
	}

	@Entity(name = "SecondChild")
	public static class SecondChild {
		@EmbeddedId
		private SecondChildId id;

		private String name;

		public SecondChild() {
		}

		public SecondChild(FirstChild firstChild, BigDecimal bigDecimalNum, String name) {
			this.id = new SecondChildId( bigDecimalNum, firstChild );
			this.name = name;
		}
	}

	@Embeddable
	public static class SecondChildId {
		private BigDecimal bigDecimalNum;

		@ManyToOne
		@JoinColumn(name = "FIRST_CHILD_CODE", referencedColumnName = "FIRST_CHILD_CODE")
		private FirstChild firstChild;

		public SecondChildId() {
		}

		public SecondChildId(BigDecimal bigDecimalNum, FirstChild firstChild) {
			this.bigDecimalNum = bigDecimalNum;
			this.firstChild = firstChild;
		}
	}

}

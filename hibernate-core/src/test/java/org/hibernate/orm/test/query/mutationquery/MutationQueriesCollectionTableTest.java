package org.hibernate.orm.test.query.mutationquery;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;

import static org.assertj.core.api.Assertions.assertThat;

@SessionFactory
@DomainModel(annotatedClasses = {
		MutationQueriesCollectionTableTest.Base1.class,
		MutationQueriesCollectionTableTest.Table1.class,
		MutationQueriesCollectionTableTest.Base2.class,
		MutationQueriesCollectionTableTest.Sub2.class
})
public class MutationQueriesCollectionTableTest {

	@BeforeEach
	public void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Sub2( 1L, "test", "a" ) );
			session.persist( new Sub2( 2L, "other", "b" ) );
		} );
	}

	@AfterEach
	public void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19740")
	public void testDelete(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.createQuery( "delete from Table1 where name = :name" )
					.setParameter( "name", "test" )
					.executeUpdate();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21448")
	public void testDeleteSubclassCollection(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat(
				session.createMutationQuery( "delete from Base2 where name = :name" )
						.setParameter( "name", "test" )
						.executeUpdate()
		).isEqualTo( 1 ) );
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select r from Sub2 s join s.roles r", String.class ).getResultList()
		).containsExactly( "b" ) );
	}

	@Entity(name = "Base1")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	public abstract static class Base1 {

		@Id
		private Long id;

		@SuppressWarnings("unused")
		private String name;

		@ElementCollection
		private List<String> roles;

	}

	@Entity(name = "Table1")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	public static class Table1 extends Base1 {

	}

	// only the subclass has a collection
	@Entity(name = "Base2")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	public static class Base2 {

		@Id
		private Long id;

		private String name;

		public Base2() {
		}

		public Base2(Long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Entity(name = "Sub2")
	public static class Sub2 extends Base2 {

		@ElementCollection
		private List<String> roles = new ArrayList<>();

		public Sub2() {
		}

		public Sub2(Long id, String name, String role) {
			super( id, name );
			roles.add( role );
		}
	}
}

package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Bag;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.dialect.SybaseASEDialect;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		SybaseCollectionFetchLargePageTest.Parent.class,
		SybaseCollectionFetchLargePageTest.Child.class
})
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialect(SybaseASEDialect.class)
class SybaseCollectionFetchLargePageTest {
	@BeforeAll
	void createOwners(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			// More owners than Sybase permits JDBC parameters, with one nonempty bag.
			for ( int id = 1; id <= 2002; id++ ) {
				var parent = new Parent();
				parent.id = id;
				session.persist( parent );
				if ( id == 1 ) {
					var child = new Child();
					child.id = 12;
					child.parent = parent;
					parent.children.add( child );
					session.persist( child );
				}
			}
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20911")
	void twoStatementsBeyondParameterLimit(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.enableFilter( "largePageMinimum" ).setParameter( "minimum", 12 );
			var inspector = scope.getCollectingStatementInspector();
			inspector.clear();
			var parents = session.createSelectionQuery(
					"from LargePageParent p left join fetch p.children order by p.id",
					Parent.class
			).setMaxResults( 2002 ).getResultList();
			assertThat( parents ).hasSize( 2002 );
			assertThat( inspector.getSqlQueries() ).hasSize( 2 );
			assertThat( parents.get( 0 ).children ).extracting( child -> child.id ).containsExactly( 12 );
			assertThat( parents.subList( 1, parents.size() ) ).allSatisfy( parent -> {
				assertThat( Hibernate.isInitialized( parent.children ) ).isTrue();
				assertThat( parent.children ).isEmpty();
			} );
		} );
	}

	@Entity(name = "LargePageParent")
	@Table(name = "sybase_bulk_parent")
	@FilterDef(name = "largePageMinimum", parameters = @ParamDef(name = "minimum", type = Integer.class))
	static class Parent {
		@Id
		int id;
		@Bag
		@OneToMany(mappedBy = "parent")
		@Filter(name = "largePageMinimum", condition = "id >= :minimum")
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "LargePageChild")
	@Table(name = "sybase_bulk_child")
	static class Child {
		@Id
		int id;
		@ManyToOne(fetch = FetchType.LAZY)
		Parent parent;
	}
}

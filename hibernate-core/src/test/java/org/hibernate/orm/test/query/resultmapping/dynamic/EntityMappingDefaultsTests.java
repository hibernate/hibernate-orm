package org.hibernate.orm.test.query.resultmapping.dynamic;

import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.Table;
import jakarta.persistence.sql.ResultSetMapping;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// An entity mapping without field mappings reads every attribute, including the
/// identifier, from its default column.
@JiraKey("HHH-21449")
@DomainModel(annotatedClasses = {
		EntityMappingDefaultsTests.Advertisement.class,
		EntityMappingDefaultsTests.Billboard.class,
		EntityMappingDefaultsTests.Commercial.class
})
@SessionFactory
public class EntityMappingDefaultsTests {

	@BeforeEach
	void setUp(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var billboard = new Billboard();
			billboard.id = 1;
			billboard.sponsor = "Acme";
			billboard.location = "Main Street";
			session.persist( billboard );

			var commercial = new Commercial();
			commercial.id = 2;
			commercial.sponsor = "Acme";
			commercial.network = "Channel 5";
			session.persist( commercial );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	void testHierarchyWithoutFields(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity( Advertisement.class, "MEDIA" );
			var result = session.createNativeQuery(
							"select * from advertisements where sponsor = ?1 order by id",
							mapping
					)
					.setParameter( 1, "Acme" )
					.getResultList();

			assertThat( result ).hasSize( 2 );
			assertThat( result.get( 0 ) ).isInstanceOfSatisfying( Billboard.class, (billboard) -> {
				assertThat( billboard.id ).isEqualTo( 1 );
				assertThat( billboard.location ).isEqualTo( "Main Street" );
			} );
			assertThat( result.get( 1 ) ).isInstanceOfSatisfying( Commercial.class, (commercial) -> {
				assertThat( commercial.id ).isEqualTo( 2 );
				assertThat( commercial.network ).isEqualTo( "Channel 5" );
			} );
		} );
	}

	@Test
	void testHierarchyWithFields(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Advertisement.class,
					"MEDIA",
					ResultSetMapping.field( Advertisement.class, Integer.class, "id", "id" ),
					ResultSetMapping.field( Advertisement.class, String.class, "sponsor", "sponsor" ),
					ResultSetMapping.field( Billboard.class, String.class, "location", "location" ),
					ResultSetMapping.field( Commercial.class, String.class, "network", "network" )
			);
			var result = session.createNativeQuery( "select * from advertisements order by id", mapping )
					.getResultList();

			assertThat( result ).hasSize( 2 );
			assertThat( result.get( 0 ) ).isInstanceOfSatisfying( Billboard.class,
					(billboard) -> assertThat( billboard.location ).isEqualTo( "Main Street" ) );
			assertThat( result.get( 1 ) ).isInstanceOfSatisfying( Commercial.class,
					(commercial) -> assertThat( commercial.network ).isEqualTo( "Channel 5" ) );
		} );
	}

	@Entity(name = "Advertisement")
	@Table(name = "advertisements")
	@Inheritance
	@DiscriminatorColumn(name = "MEDIA")
	public static abstract class Advertisement {
		@Id
		public int id;
		@Column(nullable = false)
		public String sponsor;
	}

	@Entity(name = "Billboard")
	@DiscriminatorValue("billboard")
	public static class Billboard extends Advertisement {
		public String location;
	}

	@Entity(name = "Commercial")
	@DiscriminatorValue("television")
	public static class Commercial extends Advertisement {
		public String network;
	}
}

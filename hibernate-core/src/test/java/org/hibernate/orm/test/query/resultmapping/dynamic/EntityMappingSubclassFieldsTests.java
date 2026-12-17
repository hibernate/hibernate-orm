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
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// Field mappings for attributes of subclasses, resolved using the container type
/// of the field mapping.
@DomainModel(annotatedClasses = {
		EntityMappingSubclassFieldsTests.Ad.class,
		EntityMappingSubclassFieldsTests.Poster.class,
		EntityMappingSubclassFieldsTests.Spot.class
})
@SessionFactory
public class EntityMappingSubclassFieldsTests {

	@BeforeAll
	void setUp(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var poster = new Poster();
			poster.id = 1;
			poster.detail = "Main Street";
			poster.width = 3;
			session.persist( poster );

			var spot = new Spot();
			spot.id = 2;
			spot.detail = "Channel 5";
			session.persist( spot );
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21477")
	void testSameNamedAttributesOfSiblings(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Ad.class,
					"kind",
					ResultSetMapping.field( Ad.class, Integer.class, "id", "id" ),
					ResultSetMapping.field( Poster.class, Integer.class, "width", "poster_width" ),
					ResultSetMapping.field( Poster.class, String.class, "detail", "poster_detail" ),
					ResultSetMapping.field( Spot.class, String.class, "detail", "spot_detail" )
			);
			var result = session.createNativeQuery(
							"select id, kind, width as poster_width, loc as poster_detail, net as spot_detail"
									+ " from ads order by id",
							mapping
					)
					.getResultList();

			assertThat( result ).hasSize( 2 );
			assertThat( result.get( 0 ) ).isInstanceOfSatisfying( Poster.class, (poster) -> {
				assertThat( poster.detail ).isEqualTo( "Main Street" );
				assertThat( poster.width ).isEqualTo( 3 );
			} );
			assertThat( result.get( 1 ) ).isInstanceOfSatisfying( Spot.class,
					(spot) -> assertThat( spot.detail ).isEqualTo( "Channel 5" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21477")
	void testAttributesOfSubclassesThroughSuperclass(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Ad.class,
					"kind",
					ResultSetMapping.field( Ad.class, Integer.class, "id", "id" ),
					ResultSetMapping.field( Ad.class, Integer.class, "width", "width" ),
					ResultSetMapping.field( Ad.class, String.class, "detail", "detail" )
			);
			var result = session.createNativeQuery(
							"select id, kind, width, coalesce(loc, net) as detail from ads order by id",
							mapping
					)
					.getResultList();

			assertThat( result ).hasSize( 2 );
			assertThat( result.get( 0 ) ).isInstanceOfSatisfying( Poster.class,
					(poster) -> assertThat( poster.detail ).isEqualTo( "Main Street" ) );
			assertThat( result.get( 1 ) ).isInstanceOfSatisfying( Spot.class,
					(spot) -> assertThat( spot.detail ).isEqualTo( "Channel 5" ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21477")
	void testAttributeOfSibling(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Ad.class,
					"kind",
					ResultSetMapping.field( Spot.class, Integer.class, "width", "width" )
			);
			assertThrows( IllegalArgumentException.class,
					() -> session.createNativeQuery( "select * from ads", mapping ) );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21477")
	void testUnknownAttribute(SessionFactoryScope factoryScope) {
		factoryScope.inTransaction( (session) -> {
			var mapping = ResultSetMapping.entity(
					Ad.class,
					"kind",
					ResultSetMapping.field( Ad.class, String.class, "title", "title" )
			);
			assertThrows( IllegalArgumentException.class,
					() -> session.createNativeQuery( "select * from ads", mapping ) );
		} );
	}

	@Entity(name = "Ad")
	@Table(name = "ads")
	@Inheritance
	@DiscriminatorColumn(name = "kind")
	public static abstract class Ad {
		@Id
		public int id;
	}

	@Entity(name = "Poster")
	@DiscriminatorValue("poster")
	public static class Poster extends Ad {
		@Column(name = "loc")
		public String detail;
		public Integer width;
	}

	@Entity(name = "Spot")
	@DiscriminatorValue("spot")
	public static class Spot extends Ad {
		@Column(name = "net")
		public String detail;
	}
}

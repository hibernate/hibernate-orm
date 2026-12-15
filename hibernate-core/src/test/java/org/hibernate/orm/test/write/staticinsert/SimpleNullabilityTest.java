package org.hibernate.orm.test.write.staticinsert;

import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Steve Ebersole
 */
public class SimpleNullabilityTest {
	@Test
	@DomainModel(annotatedClasses = Tester.class)
	void checkIt(DomainModelScope scope) {
		final PersistentClass entityBinding = scope.getEntityBinding( Tester.class );
		final Property descriptionProperty = entityBinding.getProperty( "description" );
		assertThat( descriptionProperty.isOptional() ).isTrue();
		assertThat( descriptionProperty.getColumns().get( 0 ).isNullable() ).isTrue();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@DomainModel(annotatedClasses = Tester.class)
	void explicitColumnNullabilityOverridesPrimitiveInference(DomainModelScope scope) {
		final var mapping = scope.getEntityBinding( Tester.class );
		for ( var name : new String[] { "nullablePrimitive", "defaultNullableColumn" } ) {
			final var property = mapping.getProperty( name );
			assertThat( property.isOptional() ).as( name ).isFalse();
			assertThat( property.getColumns().get( 0 ).isNullable() ).as( name ).isTrue();
		}
		for ( var name : new String[] { "primitiveValue", "requiredPrimitive", "requiredReference", "nonnullPrimitive", "requiredColumn" } ) {
			final var property = mapping.getProperty( name );
			assertThat( property.isOptional() ).as( name ).isFalse();
			assertThat( property.getColumns().get( 0 ).isNullable() ).as( name ).isFalse();
		}
		assertThat( mapping.getIdentifier().getColumns().get( 0 ).isNullable() ).isFalse();
		assertThat( mapping.getVersion().getColumns().get( 0 ).isNullable() ).isFalse();
	}

	@Entity(name="Tester")
	@Table(name="Tester")
	@SecondaryTable(name="Tester2")
	public static class Tester {
		@Id
		private Integer id;
		private String name;
		@Column(table = "Tester2")
		private String description;
		private int primitiveValue;
		@Column(nullable = true)
		private int nullablePrimitive;
		@Column
		private int defaultNullableColumn;
		@Basic(optional = false)
		@Column(nullable = true)
		private int requiredPrimitive;
		@Basic(optional = false)
		private Integer requiredReference;
		@Nonnull
		@Column(nullable = true)
		private int nonnullPrimitive;
		@Column(nullable = false)
		private int requiredColumn;
		@Version
		private int version;

	}
}

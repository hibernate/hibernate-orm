package org.hibernate.orm.test.embeddable;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.IdClass;
import java.io.Serializable;
import org.hibernate.mapping.Collection;
import org.hibernate.testing.orm.junit.Jira;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.mapping.Component;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.internal.EmbeddedAttributeMapping;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies which superclass state an embeddable inherits as persistent state.
/// State declared on a superclass which is not a managed type must not become
/// persistent, while state declared on a `@MappedSuperclass` must.
///
/// @author Steve Ebersole
@DomainModel(
		annotatedClasses = {
				EmbeddableNonManagedSuperclassTest.PlainHolder.class,
				EmbeddableNonManagedSuperclassTest.MappedHolder.class,
				EmbeddableNonManagedSuperclassTest.ElementHolder.class,
				EmbeddableNonManagedSuperclassTest.EmbeddedIdHolder.class,
				EmbeddableNonManagedSuperclassTest.IdClassHolder.class
		}
)
@SessionFactory
public class EmbeddableNonManagedSuperclassTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void nonManagedSuperclassBootModel(DomainModelScope scope) {
		assertThat( bootAttributeNames( scope, PlainHolder.class ) ).containsExactly( "valueState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void nonManagedSuperclassRuntimeModel(SessionFactoryScope scope) {
		assertThat( runtimeAttributeNames( scope, PlainHolder.class ) ).containsExactly( "valueState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void mappedSuperclassBootModel(DomainModelScope scope) {
		assertThat( bootAttributeNames( scope, MappedHolder.class ) )
				.containsExactlyInAnyOrder( "mappedBaseState", "mappedValueState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void mappedSuperclassRuntimeModel(SessionFactoryScope scope) {
		assertThat( runtimeAttributeNames( scope, MappedHolder.class ) )
				.containsExactlyInAnyOrder( "mappedBaseState", "mappedValueState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void nonManagedSuperclassOfCollectionElement(DomainModelScope scope) {
		final var entityBinding = scope.getDomainModel().getEntityBinding( ElementHolder.class.getName() );
		final var collection = (Collection) entityBinding.getProperty( "values" ).getValue();
		final var component = (Component) collection.getElement();
		assertThat( component.getProperties().stream().map( Property::getName ).toList() )
				.containsExactly( "valueState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void nonManagedSuperclassOfEmbeddedId(DomainModelScope scope) {
		final var entityBinding = scope.getDomainModel().getEntityBinding( EmbeddedIdHolder.class.getName() );
		final var component = (Component) entityBinding.getIdentifier();
		assertThat( component.getProperties().stream().map( Property::getName ).toList() )
				.containsExactly( "keyState" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21422")
	void nonManagedSuperclassOfIdClass(SessionFactoryScope scope) {
		// unlike an embeddable, an id class is not a managed type
		// and its whole class hierarchy contributes to the identifier
		scope.inTransaction( session -> {
			final var holder = new IdClassHolder();
			holder.keyOne = 1;
			holder.keyTwo = 2;
			session.persist( holder );
		} );
		scope.inTransaction( session -> {
			final var key = new Key();
			key.keyOne = 1;
			key.keyTwo = 2;
			assertThat( session.find( IdClassHolder.class, key ) ).isNotNull();
		} );
		scope.dropData();
	}

	private static List<String> bootAttributeNames(DomainModelScope scope, Class<?> entityClass) {
		final var entityBinding = scope.getDomainModel().getEntityBinding( entityClass.getName() );
		final var component = (Component) entityBinding.getProperty( "value" ).getValue();
		return component.getProperties().stream().map( Property::getName ).toList();
	}

	private static List<String> runtimeAttributeNames(SessionFactoryScope scope, Class<?> entityClass) {
		final var entityDescriptor = scope.getSessionFactory()
				.getMappingMetamodel()
				.getEntityDescriptor( entityClass );
		final var embedded = (EmbeddedAttributeMapping) entityDescriptor.findAttributeMapping( "value" );
		final var names = new ArrayList<String>();
		embedded.getEmbeddableTypeDescriptor()
				.forEachAttributeMapping( attribute -> names.add( attribute.getAttributeName() ) );
		return names;
	}

	public static class Base {
		String baseState;
	}

	@Embeddable
	public static class Value extends Base {
		String valueState;
	}

	@Entity(name = "PlainHolder")
	public static class PlainHolder {
		@Id
		Integer id;
		@Embedded
		Value value;
	}

	@Entity(name = "ElementHolder")
	public static class ElementHolder {
		@Id
		Integer id;
		@ElementCollection
		List<Value> values;
	}

	public static class KeyBase implements Serializable {
		Integer baseKeyState;
	}

	@Embeddable
	public static class KeyValue extends KeyBase {
		Integer keyState;
	}

	@Entity(name = "EmbeddedIdHolder")
	public static class EmbeddedIdHolder {
		@EmbeddedId
		KeyValue id;
	}

	public static class KeyStart implements Serializable {
		Integer keyOne;
	}

	public static class Key extends KeyStart {
		Integer keyTwo;
	}

	@Entity(name = "IdClassHolder")
	@IdClass(Key.class)
	public static class IdClassHolder {
		@Id
		Integer keyOne;
		@Id
		Integer keyTwo;
	}

	@MappedSuperclass
	public static class MappedBase {
		String mappedBaseState;
	}

	@Embeddable
	public static class MappedValue extends MappedBase {
		String mappedValueState;
	}

	@Entity(name = "MappedHolder")
	public static class MappedHolder {
		@Id
		Integer id;
		@Embedded
		MappedValue value;
	}
}

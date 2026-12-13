package org.hibernate.orm.test.fetchprofiles.nested;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.AnnotationException;
import org.hibernate.HibernateException;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.FetchProfile;
import org.hibernate.annotations.FetchProfileOverride;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link FetchMode#NESTED} is rejected by {@link Fetch}, with lazy fetching,
 * and for an association which is not a collection.
 */
@ServiceRegistry
class NestedFetchProfileValidationTest {

	private static void buildMetadata(ServiceRegistryScope scope, Class<?>... classes) {
		MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), classes );
	}

	@Test
	void fetchAnnotationOfCollection(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> buildMetadata( scope, FetchedCollection.class, Child.class ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( "children" )
				.hasMessageContaining( "@Fetch(NESTED)" );
	}

	@Test
	void fetchAnnotationOfToOne(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> buildMetadata( scope, FetchedToOne.class, Child.class ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( "child" )
				.hasMessageContaining( "@Fetch(NESTED)" );
	}

	@Test
	void lazyFetchOverride(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> buildMetadata( scope, LazyFetchOverride.class, Child.class ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( "lazy-override" )
				.hasMessageContaining( "mode=NESTED" );
	}

	@Test
	void lazyFetchProfileOverride(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> buildMetadata( scope, LazyFetchProfileOverride.class, Child.class ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessageContaining( "children" )
				.hasMessageContaining( "mode=NESTED" );
	}

	@Test
	void fetchOverrideOfToOne(ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingTestHelper.buildMetadata( scope.getRegistry(), ToOneFetchOverride.class, Child.class );
		assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( metadata ).close() )
				.isInstanceOf( HibernateException.class )
				.hasMessageContaining( "to-one-override" )
				.hasMessageContaining( "not a collection" );
	}

	@Entity(name = "NFPVChild")
	static class Child {
		@Id
		Long id;
	}

	@Entity(name = "NFPVFetchedCollection")
	static class FetchedCollection {
		@Id
		Long id;
		@OneToMany
		@Fetch(FetchMode.NESTED)
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "NFPVFetchedToOne")
	static class FetchedToOne {
		@Id
		Long id;
		@ManyToOne
		@Fetch(FetchMode.NESTED)
		Child child;
	}

	@Entity(name = "NFPVLazyFetchOverride")
	@FetchProfile(name = "lazy-override", fetchOverrides = @FetchProfile.FetchOverride(
			entity = LazyFetchOverride.class, association = "children", mode = FetchMode.NESTED, fetch = FetchType.LAZY))
	static class LazyFetchOverride {
		@Id
		Long id;
		@OneToMany
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "NFPVLazyFetchProfileOverride")
	@FetchProfile(name = "lazy-profile-override")
	static class LazyFetchProfileOverride {
		@Id
		Long id;
		@OneToMany
		@FetchProfileOverride(profile = "lazy-profile-override", mode = FetchMode.NESTED, fetch = FetchType.LAZY)
		List<Child> children = new ArrayList<>();
	}

	@Entity(name = "NFPVToOneFetchOverride")
	@FetchProfile(name = "to-one-override", fetchOverrides = @FetchProfile.FetchOverride(
			entity = ToOneFetchOverride.class, association = "child", mode = FetchMode.NESTED))
	static class ToOneFetchOverride {
		@Id
		Long id;
		@ManyToOne(fetch = FetchType.LAZY)
		Child child;
	}
}

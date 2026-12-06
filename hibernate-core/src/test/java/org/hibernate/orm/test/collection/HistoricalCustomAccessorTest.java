package org.hibernate.orm.test.collection;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.Hibernate;
import org.hibernate.annotations.AttributeAccessor;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.property.access.internal.PropertyAccessStrategyFieldImpl;
import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.property.access.spi.Setter;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@DomainModel(annotatedClasses = {
		HistoricalCustomAccessorTest.Parent.class,
		HistoricalCustomAccessorTest.Child.class,
		HistoricalCustomAccessorTest.DirectOwner.class
})
@SessionFactory
class HistoricalCustomAccessorTest {
	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-5014")
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void customAccessorCopiesEagerList(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Parent.class );
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			parent.label = "loaded";
			for ( int id = 1; id <= 3; id++ ) {
				var child = new Child();
				child.id = id;
				parent.children.add( child );
			}
			session.persist( parent );
			session.flush();
			session.clear();
			var found = session.find( Parent.class, 1 );
			assertEquals( "loaded", found.label );
			assertEquals( 1, found.setterCalls, "Custom accessor was invoked during loading" );
			assertEquals( 3, found.children.size(), "Custom accessor copied collection contents" );
		} );
		assertNotNull( persister.getRepresentationStrategy().getCollectionSkippingWriter() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-14399")
	void directCustomAccessorAcceptsUninitializedCollections(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( DirectOwner.class );
		scope.inTransaction( session -> {
			var owner = new DirectOwner();
			owner.id = 1;
			owner.elements.addAll( List.of( "a", "b", "c" ) );
			session.persist( owner );
		} );
		scope.inSession( session -> {
			var owner = session.find( DirectOwner.class, 1 );
			assertEquals( 1, owner.assignments );
			assertFalse( owner.initializedAtAssignment );
			assertEquals( List.of( "a", "b", "c" ), owner.elements );
		} );
		assertNull( persister.getCollectionSetter() );
	}

	public static class CopyingAccessStrategy implements PropertyAccessStrategy {
		@Override
		public PropertyAccess buildPropertyAccess(
				PropertyAccessorService service,
				Class<?> containerJavaType,
				String propertyName,
				boolean setterRequired
		) {
			var delegate = PropertyAccessStrategyFieldImpl.INSTANCE.buildPropertyAccess(
					service,
					containerJavaType,
					propertyName,
					setterRequired
			);
			var access = delegate.getPropertyValueAccessor();
			var copyingAccess = PropertyValueAccessor.standard(
					access::get,
					(target, value) -> {
						if ( value != null ) {
							var copy = new ArrayList<>();
							copy.addAll( (List<?>) value );
							access.set( target, copy );
							( (Parent) target ).setterCalls++;
						}
					},
					containerJavaType,
					propertyName
			);
			return new PropertyAccess() {
				@Override
				public PropertyAccessStrategy getPropertyAccessStrategy() {
					return CopyingAccessStrategy.this;
				}

				@Override
				public Getter getGetter() {
					return delegate.getGetter();
				}

				@Override
				public Setter getSetter() {
					// Legacy metadata describes the storage field, while the actual accessor copies its value.
					return delegate.getSetter();
				}

				@Override
				public PropertyValueAccessor getPropertyValueAccessor() {
					return copyingAccess;
				}
			};
		}
	}

	@Entity(name = "AccessorParent")
	static class Parent {
		@Id
		int id;
		String label;
		transient int setterCalls;

		@OneToMany(fetch = FetchType.EAGER, cascade = CascadeType.ALL)
		@JoinColumn(name = "ParentId")
		@OrderColumn(name = "ParentIndex")
		@AttributeAccessor(strategy = CopyingAccessStrategy.class)
		List<Child> children = new ArrayList<>();

		public List<Child> getChildren() {
			return children;
		}

		public void setChildren(List<Child> children) {
			this.children = children;
		}
	}

	@Entity(name = "AccessorChild")
	static class Child {
		@Id
		int id;
	}

	public static class DirectAccessStrategy implements PropertyAccessStrategy {
		@Override
		public PropertyAccess buildPropertyAccess(
				PropertyAccessorService service,
				Class<?> containerJavaType,
				String propertyName,
				boolean setterRequired
		) {
			var delegate = PropertyAccessStrategyFieldImpl.INSTANCE.buildPropertyAccess(
					service,
					containerJavaType,
					propertyName,
					setterRequired
			);
			var fieldAccess = delegate.getPropertyValueAccessor();
			var directAccess = PropertyValueAccessor.standard(
					fieldAccess::get,
					(target, value) -> {
						var owner = (DirectOwner) target;
						owner.assignments++;
						owner.initializedAtAssignment = Hibernate.isInitialized( value );
						fieldAccess.set( target, value );
					},
					containerJavaType,
					propertyName
			);
			return new PropertyAccess() {
				@Override
				public PropertyAccessStrategy getPropertyAccessStrategy() {
					return DirectAccessStrategy.this;
				}

				@Override
				public Getter getGetter() {
					return delegate.getGetter();
				}

				@Override
				public Setter getSetter() {
					return new Setter() {
						@Override
						public void set(Object target, Object value) {
							directAccess.set( target, value );
						}

						@Override
						public String getMethodName() {
							return null;
						}

						@Override
						public Method getMethod() {
							return null;
						}
					};
				}

				@Override
				public boolean canSetUninitializedCollection() {
					return true;
				}

				@Override
				public PropertyValueAccessor getPropertyValueAccessor() {
					return directAccess;
				}
			};
		}
	}

	@Entity(name = "DirectAccessorOwner")
	static class DirectOwner {
		@Id
		int id;
		@ElementCollection(fetch = FetchType.EAGER)
		@Fetch(FetchMode.SELECT)
		@OrderColumn
		@AttributeAccessor(strategy = DirectAccessStrategy.class)
		List<String> elements = new ArrayList<>();
		transient int assignments;
		transient boolean initializedAtAssignment;
	}

}

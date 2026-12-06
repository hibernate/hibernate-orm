package org.hibernate.orm.test.collection;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.AttributeAccessor;
import org.hibernate.property.access.internal.PropertyAccessStrategyBasicImpl;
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

@DomainModel(annotatedClasses = { HistoricalCustomAccessorTest.Parent.class, HistoricalCustomAccessorTest.Child.class })
@SessionFactory
class HistoricalCustomAccessorTest {
	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-5014")
	void customAccessorCopiesEagerList(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var parent = new Parent();
			parent.id = 1;
			for ( int id = 1; id <= 3; id++ ) {
				var child = new Child();
				child.id = id;
				parent.children.add( child );
			}
			session.persist( parent );
			session.flush();
			session.clear();
			var found = session.find( Parent.class, 1 );
			System.out.println( "HHH-5014: copied size=" + found.children.size() + ", accessor calls=" + found.setterCalls );
			assertEquals( 1, found.setterCalls, "Custom accessor was invoked during loading" );
			assertEquals( 3, found.children.size(), "Custom accessor copied collection contents" );
		} );
	}

	public static class CopyingAccessStrategy implements PropertyAccessStrategy {
		@Override
		public PropertyAccess buildPropertyAccess(
				PropertyAccessorService service,
				Class<?> containerJavaType,
				String propertyName,
				boolean setterRequired
		) {
			var delegate = PropertyAccessStrategyBasicImpl.INSTANCE.buildPropertyAccess(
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
					return new Setter() {
						@Override
						public void set(Object target, Object value) {
							copyingAccess.set( target, value );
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
}

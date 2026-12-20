package org.hibernate.orm.test.metamodel.representation.resolver.custom;

import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.Map;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.model.domain.internal.MapMember;
import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.property.access.spi.Setter;

/**
 * Reads and writes an attribute of a {@link Document}.
 */
public class DocumentPropertyAccess implements PropertyAccess {
	public static final PropertyAccessStrategy STRATEGY = new PropertyAccessStrategy() {
		@Override
		public PropertyAccess buildPropertyAccess(
				PropertyAccessorService propertyAccessorService,
				Class<?> containerJavaType,
				String propertyName,
				boolean setterRequired) {
			return new DocumentPropertyAccess( propertyName, Object.class );
		}
	};

	private final String name;
	private final Class<?> type;
	private final PropertyValueAccessor valueAccessor;

	public DocumentPropertyAccess(String name, Class<?> type) {
		this.name = name;
		this.type = type;
		this.valueAccessor = PropertyValueAccessor.standard(
				owner -> ( (Document) owner ).get( name ),
				(target, value) -> ( (Document) target ).set( name, value ),
				Document.class,
				name
		);
	}

	@Override
	public PropertyAccessStrategy getPropertyAccessStrategy() {
		return STRATEGY;
	}

	@Override
	public Getter getGetter() {
		return new Getter() {
			@Override
			public Object get(Object owner) {
				return ( (Document) owner ).get( name );
			}

			@Override
			public Object getForInsert(Object owner, Map<Object, Object> mergeMap, SharedSessionContractImplementor session) {
				return get( owner );
			}

			@Override
			public Class<?> getReturnTypeClass() {
				return type;
			}

			@Override
			public Type getReturnType() {
				return type;
			}

			@Override
			public Member getMember() {
				return new MapMember( name, type );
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
	public Setter getSetter() {
		return new Setter() {
			@Override
			public void set(Object target, Object value) {
				( (Document) target ).set( name, value );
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
		return valueAccessor;
	}
}

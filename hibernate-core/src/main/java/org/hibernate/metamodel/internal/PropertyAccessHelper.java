package org.hibernate.metamodel.internal;

import java.lang.reflect.Modifier;
import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.BitSet;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;

import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.mapping.Backref;
import org.hibernate.mapping.IndexBackref;
import org.hibernate.mapping.Property;
import org.hibernate.accessor.AccessorFactory;
import org.hibernate.accessor.Instantiator;
import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.property.access.internal.PropertyAccessEmbeddedImpl;
import org.hibernate.property.access.internal.PropertyAccessStrategyBackRefImpl;
import org.hibernate.property.access.internal.PropertyAccessStrategyIndexBackRefImpl;
import org.hibernate.property.access.spi.BuiltInPropertyAccessStrategies;
import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.GetterFieldImpl;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessStrategyResolver;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.SetterFieldImpl;

import static org.hibernate.internal.util.StringHelper.isNotEmpty;

class PropertyAccessHelper {

	/**
	 * The class from which the member of a persistent attribute is to be located.
	 * <p>
	 * This is the mapped class itself, except where the attribute is a field
	 * declared by a superclass and hidden by a field of the same name which is
	 * not persistent, declared by the mapped class or by a class between the
	 * two. A lookup by name from the mapped class would then find the wrong
	 * field, so the lookup starts from the declaring class instead.
	 */
	static Class<?> accessContainer(Property bootAttributeDescriptor, Class<?> mappedClass) {
		final var member = bootAttributeDescriptor.getMemberDetails();
		if ( member == null || !member.isField() || member.getDeclaringType() == null ) {
			return mappedClass;
		}
		final String declaringClassName = member.getDeclaringType().getClassName();
		boolean hidden = false;
		for ( Class<?> type = mappedClass; type != null && type != Object.class; type = type.getSuperclass() ) {
			if ( type.getName().equals( declaringClassName ) ) {
				return hidden ? type : mappedClass;
			}
			for ( var field : type.getDeclaredFields() ) {
				if ( field.getName().equals( member.getName() ) && !Modifier.isStatic( field.getModifiers() ) ) {
					hidden = true;
				}
			}
		}
		return mappedClass;
	}

	static PropertyAccessStrategy propertyAccessStrategy(
			Property bootAttributeDescriptor,
			Class<?> mappedClass,
			StrategySelector strategySelector, PropertyAccessStrategyResolver propertyAccessStrategyResolver) {
		final var strategy = bootAttributeDescriptor.getPropertyAccessStrategy( mappedClass, propertyAccessStrategyResolver );
		if ( strategy != null ) {
			return strategy;
		}
		else {
			final String propertyAccessorName = bootAttributeDescriptor.getPropertyAccessorName();
			if ( isNotEmpty( propertyAccessorName ) ) {
				// handle explicitly specified attribute accessor
				return strategySelector.resolveStrategy( PropertyAccessStrategy.class, propertyAccessorName );
			}
			else {
				if ( bootAttributeDescriptor instanceof Backref backref ) {
					return new PropertyAccessStrategyBackRefImpl(
							backref.getCollectionRole(),
							backref.getEntityName()
					);
				}
				else if ( bootAttributeDescriptor instanceof IndexBackref indexBackref ) {
					return new PropertyAccessStrategyIndexBackRefImpl(
							indexBackref.getCollectionRole(),
							indexBackref.getEntityName()
					);
				}
				else {
					// for now...
					return BuiltInPropertyAccessStrategies.MIXED.getStrategy();
				}
			}
		}
	}

	static @Nullable Instantiator<?> resolveInstantiator(
			Class<?> clazz,
			PropertyAccessorService accessorService) {
		if ( clazz.isInterface() || Modifier.isAbstract( clazz.getModifiers() ) ) {
			return null;
		}
		try {
			final Constructor<?> constructor = clazz.getDeclaredConstructor();
			if ( Modifier.isPrivate( constructor.getModifiers() ) ) {
				return null;
			}
			return accessorService.hibernateAccessorFactory().instantiator( constructor );
		}
		catch (NoSuchMethodException e) {
			return null;
		}
	}

	record MultiValueAccessors(
			@Nullable MultiValueReader reader,
			@Nullable MultiValueWriter writer) {
		static final MultiValueAccessors NONE = new MultiValueAccessors( null, null );
	}

	static MultiValueAccessors buildMultiValueAccessors(
			AccessorFactory factory,
			Class<?> clazz,
			Collection<PropertyAccess> propertyAccesses) {
		final var getterMembers = extractGetterMembers( propertyAccesses );
		if ( getterMembers == null ) {
			return MultiValueAccessors.NONE;
		}
		final var setterMembers = extractSetterMembers( propertyAccesses );
		final var reader = tryMultiValueReader( factory, clazz, getterMembers );
		final var writer = setterMembers != null
				? tryMultiValueWriter( factory, clazz, setterMembers )
				: null;
		return new MultiValueAccessors( reader, writer );
	}

	static @Nullable Supplier<MultiValueWriter> prepareCollectionSkippingWriter(
			PropertyAccessorService accessorService,
			Class<?> clazz,
			List<Property> properties,
			List<PropertyAccess> propertyAccesses
	) {
		BitSet skipped = null;
		for ( int i = 0; i < properties.size(); i++ ) {
			if ( properties.get( i ).getValue() instanceof org.hibernate.mapping.Collection collection
					&& !collection.isArray()
					&& !propertyAccesses.get( i ).canSetUninitializedCollection() ) {
				if ( skipped == null ) {
					skipped = new BitSet( properties.size() );
				}
				skipped.set( i );
			}
		}
		if ( skipped == null ) {
			return null;
		}
		final var members = extractSetterMembers( propertyAccesses );
		if ( members == null ) {
			return null;
		}
		if ( skipped.cardinality() == properties.size() ) {
			return () -> NO_OP_WRITER;
		}
		final var skippedProperties = skipped;
		return new Supplier<>() {
			private volatile boolean initialized;
			private MultiValueWriter writer;

			@Override
			public MultiValueWriter get() {
				if ( !initialized ) {
					synchronized ( this ) {
						if ( !initialized ) {
							try {
								writer = accessorService.createCollectionSkippingWriter( clazz, skippedProperties, members );
							}
							catch (Exception e) {
								// Use individual property access when generation is unavailable.
							}
							initialized = true;
						}
					}
				}
				return writer;
			}
		};
	}

	private static final MultiValueWriter NO_OP_WRITER = (instance, values) -> {};

	private static @Nullable MultiValueReader tryMultiValueReader(
			AccessorFactory factory, Class<?> clazz, Member[] members) {
		try {
			return factory.multiValueReader( clazz, members );
		}
		catch (Exception e) {
			return null;
		}
	}

	private static @Nullable MultiValueWriter tryMultiValueWriter(
			AccessorFactory factory, Class<?> clazz, Member[] members) {
		try {
			return factory.multiValueWriter( clazz, members );
		}
		catch (Exception e) {
			return null;
		}
	}

	private static @Nullable Member[] extractGetterMembers(Collection<PropertyAccess> propertyAccesses) {
		final var members = new Member[propertyAccesses.size()];
		int i = 0;
		for ( PropertyAccess propertyAccess : propertyAccesses ) {
			if ( propertyAccess instanceof PropertyAccessEmbeddedImpl ) {
				return null;
			}
			final Getter getter = propertyAccess.getGetter();
			if ( getter == null ) {
				return null;
			}
			if ( getter instanceof GetterFieldImpl getterField ) {
				members[i++] = getterField.getField();
			}
			else {
				final Member member = getter.getMember();
				if ( member == null ) {
					return null;
				}
				members[i++] = member;
			}
		}
		return members;
	}

	private static @Nullable Member[] extractSetterMembers(Collection<PropertyAccess> propertyAccesses) {
		final var members = new Member[propertyAccesses.size()];
		int i = 0;
		for ( PropertyAccess propertyAccess : propertyAccesses ) {
			final var setter = propertyAccess.getSetter();
			if ( setter instanceof SetterFieldImpl setterField ) {
				members[i] = setterField.getField();
			}
			else {
				final Method method = setter != null ? setter.getMethod() : null;
				if ( method == null ) {
					return null;
				}
				members[i] = method;
			}
			i++;
		}
		return members;
	}
}

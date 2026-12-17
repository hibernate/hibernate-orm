package org.hibernate.property.access.internal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.GetterFieldImpl;
import org.hibernate.property.access.spi.GetterMethodImpl;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessBuildingException;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.property.access.spi.Setter;
import org.hibernate.property.access.spi.SetterFieldImpl;
import org.hibernate.property.access.spi.SetterMethodImpl;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.util.ReflectHelper.findSetterMethod;
import static org.hibernate.internal.util.ReflectHelper.getterMethodOrNull;
import static org.hibernate.property.access.internal.AccessStrategyHelper.fieldOrNull;
import static org.hibernate.property.access.internal.AccessStrategyHelper.getAccessType;
import static org.hibernate.property.access.internal.AccessStrategyHelper.valueWriterOrNull;

/**
 * A {@link PropertyAccess} based on mix of getter/setter method and/or field.
 *
 * @author Steve Ebersole
 */
public class PropertyAccessMixedImpl implements PropertyAccess {
	private final PropertyAccessStrategy strategy;

	private final Getter getter;
	@Nullable
	private final Setter setter;
	private final PropertyValueAccessor propertyValueAccessor;
	private final boolean fieldWriter;

	public PropertyAccessMixedImpl(PropertyAccessorService propertyAccessorService, PropertyAccessStrategy strategy, Class<?> containerJavaType, String propertyName) {
		this.strategy = strategy;

		final var propertyAccessType = getAccessType( containerJavaType, propertyName );
		switch ( propertyAccessType ) {
			case FIELD: {
				fieldWriter = true;
				final var field = fieldOrNull( containerJavaType, propertyName );
				if ( field == null ) {
					throw new PropertyAccessBuildingException(
							"Could not locate field for property named [" + containerJavaType.getName() + "#" + propertyName + "]"
					);
				}
				getter = fieldGetter( containerJavaType, propertyName, field );
				setter = fieldSetter( containerJavaType, propertyName, field );
				propertyValueAccessor = PropertyValueAccessor.standard(
						propertyAccessorService.hibernateAccessorFactory().valueReader( field ),
						valueWriterOrNull( propertyAccessorService.hibernateAccessorFactory(), field ),
						containerJavaType,
						propertyName
				);
				break;
			}
			case PROPERTY: {
				fieldWriter = false;
				final var getterMethod = getterMethodOrNull( containerJavaType, propertyName );
				if ( getterMethod == null ) {
					throw new PropertyAccessBuildingException(
							"Could not locate getter for property named [" + containerJavaType.getName() + "#" + propertyName + "]"
					);
				}
				final var setterMethod = findSetterMethod( containerJavaType, propertyName, getterMethod.getReturnType() );

				getter = propertyGetter( containerJavaType, propertyName, getterMethod );
				setter = propertySetter( containerJavaType, propertyName, setterMethod );
				propertyValueAccessor = PropertyValueAccessor.standard(
						propertyAccessorService.hibernateAccessorFactory().valueReader( getterMethod ),
						propertyAccessorService.hibernateAccessorFactory().valueWriter( setterMethod ),
						containerJavaType,
						propertyName
				);
				break;
			}
			default: {
				throw new PropertyAccessBuildingException(
						"Invalid access type " + propertyAccessType + " for property named [" + containerJavaType.getName() + "#" + propertyName + "]"
				);
			}
		}
	}

	// --- //

	private static Getter fieldGetter(Class<?> containerJavaType, String propertyName, Field field) {
		return new GetterFieldImpl( containerJavaType, propertyName, field );
	}

	private static Setter fieldSetter(Class<?> containerJavaType, String propertyName, Field field) {
		return new SetterFieldImpl( containerJavaType, propertyName, field );
	}

	private static Getter propertyGetter(Class<?> containerJavaType, String propertyName, Method method) {
		return new GetterMethodImpl( containerJavaType, propertyName, method );
	}

	private static @Nullable Setter propertySetter(Class<?> containerJavaType, String propertyName, @Nullable Method method) {
		return method == null ? null : new SetterMethodImpl( containerJavaType, propertyName, method );
	}

	@Override
	public PropertyAccessStrategy getPropertyAccessStrategy() {
		return strategy;
	}

	@Override
	public Getter getGetter() {
		return getter;
	}

	@Override
	@Nullable
	public Setter getSetter() {
		return setter;
	}

	@Override
	public boolean canSetUninitializedCollection() {
		return fieldWriter;
	}

	@Override
	public PropertyValueAccessor getPropertyValueAccessor() {
		return propertyValueAccessor;
	}
}

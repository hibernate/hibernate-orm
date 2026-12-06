package org.hibernate.property.access.internal;


import org.hibernate.property.access.spi.Getter;
import org.hibernate.property.access.spi.GetterFieldImpl;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessStrategy;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.PropertyValueAccessor;
import org.hibernate.property.access.spi.Setter;
import org.hibernate.property.access.spi.SetterFieldImpl;

import static org.hibernate.internal.util.ReflectHelper.findField;
import static org.hibernate.property.access.internal.AccessStrategyHelper.valueWriterOrNull;

/**
 * @author Steve Ebersole
 * @author Gavin King
 */
public class PropertyAccessFieldImpl implements PropertyAccess {
	private final PropertyAccessStrategyFieldImpl strategy;
	private final Getter getter;
	private final Setter setter;
	private final PropertyValueAccessor propertyValueAccessor;

	public PropertyAccessFieldImpl(
			PropertyAccessorService propertyAccessorService, PropertyAccessStrategyFieldImpl strategy,
			Class<?> containerJavaType,
			final String propertyName) {
		this.strategy = strategy;

		final var field = findField( containerJavaType, propertyName );
		getter = new GetterFieldImpl( containerJavaType, propertyName, field );
		setter = new SetterFieldImpl( containerJavaType, propertyName, field );
		propertyValueAccessor = PropertyValueAccessor.standard(
				propertyAccessorService
						.hibernateAccessorFactory().valueReader( field ),
				valueWriterOrNull( propertyAccessorService.hibernateAccessorFactory(), field ),
				containerJavaType,
				propertyName
		);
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
	public Setter getSetter() {
		return setter;
	}

	@Override
	public boolean canSetUninitializedCollection() {
		return true;
	}

	@Override
	public PropertyValueAccessor getPropertyValueAccessor() {
		return propertyValueAccessor;
	}

}

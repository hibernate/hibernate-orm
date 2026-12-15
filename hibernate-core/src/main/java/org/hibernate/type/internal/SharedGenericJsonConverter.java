package org.hibernate.type.internal;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.TypeMismatchException;
import org.hibernate.boot.spi.SessionFactoryOptions;
import org.hibernate.type.descriptor.converter.spi.BasicValueConverter;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.spi.TypeConfiguration;

/// A specialized Java view of a common raw JSON document.
///
/// @author Steve Ebersole
@Internal
public final class SharedGenericJsonConverter<D> implements BasicValueConverter<D, String> {
	private final String role;
	private final JavaType<D> domain;
	private final JavaType<?> bound;
	private final TypeConfiguration types;

	public SharedGenericJsonConverter(
			String role,
			JavaType<D> domain,
			JavaType<?> bound,
			TypeConfiguration types
	) {
		this.role = role;
		this.domain = domain;
		this.bound = bound;
		this.types = types;
	}

	public void validateFactory(SessionFactoryOptions options) {
		if ( !options.getJsonFormatMapper().supportsFactoryScopedConversions() ) {
			throw new MappingException( "JSON mapper does not support factory-scoped conversions for " + role );
		}
	}

	public boolean accepts(Object value) {
		return value == null || domain.isInstance( value ) && bound.isInstance( value );
	}

	public boolean acceptsType(Class<?> type) {
		return domain.getJavaTypeClass().isAssignableFrom( type )
				&& bound.getJavaTypeClass().isAssignableFrom( type );
	}

	public boolean sameView(SharedGenericJsonConverter<?> other) {
		return domain == other.domain && bound == other.bound && types == other.types;
	}

	@Override
	public D toDomainValue(String document) {
		if ( document == null ) {
			return null;
		}
		final var value = types.getJsonFormatMapper().fromString( document, domain, types.getWrapperOptions() );
		validate( value );
		return value;
	}

	@Override
	public String toRelationalValue(D value) {
		validate( value );
		return value == null ? null
				: types.getJsonFormatMapper().toString( value, domain, types.getWrapperOptions() );
	}

	private void validate(Object value) {
		if ( !accepts( value ) ) {
			throw new TypeMismatchException( "JSON generic attribute " + role + " expects "
					+ domain.getTypeName() + " within " + bound.getTypeName()
					+ " but received " + value.getClass().getTypeName() );
		}
	}

	@Override
	public JavaType<D> getDomainJavaType() {
		return domain;
	}

	@Override
	public JavaType<String> getRelationalJavaType() {
		return StringJavaType.INSTANCE;
	}
}

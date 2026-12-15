package org.hibernate.type.internal;

import java.util.Collection;
import java.util.Map;

import org.hibernate.Internal;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.MutableMutabilityPlan;
import org.hibernate.type.descriptor.java.ObjectJavaType;
import org.hibernate.type.spi.TypeConfiguration;

/// Copies the default Object JSON view while retaining ordinary Serializable
/// domain cache entries. Query-cache disassembly still follows the existing
/// converted-basic-type relational-value machinery.
///
/// @author Steve Ebersole
@Internal
public final class SharedGenericJsonObjectMutabilityPlan extends MutableMutabilityPlan<Object> {
	private final TypeConfiguration types;

	public SharedGenericJsonObjectMutabilityPlan(TypeConfiguration types) {
		this.types = types;
	}

	@Override
	@SuppressWarnings("unchecked")
	protected Object deepCopyNotNull(Object value) {
		final var mapper = types.getJsonFormatMapper();
		final var options = types.getWrapperOptions();
		final JavaType<Object> type = value instanceof Map<?, ?> || value instanceof Collection<?>
				? ObjectJavaType.INSTANCE
				: (JavaType<Object>) types.getJavaTypeRegistry().resolveDescriptor( value.getClass() );
		return mapper.fromString( mapper.toString( value, type, options ), type, options );
	}
}

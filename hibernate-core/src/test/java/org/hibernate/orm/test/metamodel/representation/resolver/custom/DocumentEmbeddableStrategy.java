package org.hibernate.orm.test.metamodel.representation.resolver.custom;

import java.util.function.Supplier;

import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.metamodel.mapping.EmbeddableMappingType;
import org.hibernate.metamodel.spi.EmbeddableInstantiator;
import org.hibernate.metamodel.spi.EmbeddableRepresentationStrategy;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.spi.JavaTypeBasicAdaptor;

/**
 * Embeddables are {@link Document}s whose type is the embeddable's name.
 */
public class DocumentEmbeddableStrategy implements EmbeddableRepresentationStrategy {
	private final String typeName;
	private final JavaType<Document> javaType;
	private final EmbeddableInstantiator instantiator;

	public DocumentEmbeddableStrategy(
			Component bootDescriptor,
			Supplier<EmbeddableMappingType> runtimeDescriptorAccess,
			RuntimeModelCreationContext creationContext) {
		typeName = bootDescriptor.getComponentClassName();
		// not the registry's descriptor of Document: that one is the entity descriptor registered by
		// DocumentEntityStrategy, and an embeddable with an entity's Java type is taken for the hbm.xml
		// <properties/> construct
		javaType = new JavaTypeBasicAdaptor<>( Document.class );
		instantiator = new EmbeddableInstantiator() {
			@Override
			public Object instantiate(ValueAccess valueAccess) {
				final var document = new Document( typeName );
				final var values = valueAccess == null ? null : valueAccess.getValues();
				if ( values != null ) {
					runtimeDescriptorAccess.get().setValues( document, values );
				}
				return document;
			}

			@Override
			public boolean isInstance(Object object) {
				return object instanceof Document document && typeName.equals( document.getType() );
			}

			@Override
			public boolean isSameClass(Object object) {
				return isInstance( object );
			}
		};
	}

	@Override
	public RepresentationMode getMode() {
		return RepresentationMode.POJO;
	}

	@Override
	public MultiValueReader getMultiValueReader() {
		return null;
	}

	@Override
	public MultiValueWriter getMultiValueWriter() {
		return null;
	}

	@Override
	public JavaType<?> getMappedJavaType() {
		return javaType;
	}

	@Override
	public PropertyAccess resolvePropertyAccess(Property bootAttributeDescriptor) {
		return new DocumentPropertyAccess( bootAttributeDescriptor.getName(),
				bootAttributeDescriptor.getType().getReturnedClass() );
	}

	@Override
	public EmbeddableInstantiator getInstantiator() {
		return instantiator;
	}
}

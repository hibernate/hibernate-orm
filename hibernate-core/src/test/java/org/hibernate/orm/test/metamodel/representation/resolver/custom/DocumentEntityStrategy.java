package org.hibernate.orm.test.metamodel.representation.resolver.custom;

import java.util.function.Consumer;

import org.hibernate.EntityNameResolver;
import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.metamodel.spi.EntityInstantiator;
import org.hibernate.metamodel.spi.EntityRepresentationStrategy;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.proxy.ProxyFactory;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * Entities are {@link Document}s whose type is the entity name.
 */
public class DocumentEntityStrategy implements EntityRepresentationStrategy {
	public static final EntityNameResolver ENTITY_NAME_RESOLVER =
			entity -> entity instanceof Document document ? document.getType() : null;

	private final String entityName;
	private final JavaType<Document> javaType;
	private final EntityInstantiator instantiator;

	public DocumentEntityStrategy(PersistentClass bootDescriptor, RuntimeModelCreationContext creationContext) {
		entityName = bootDescriptor.getEntityName();
		javaType = creationContext.getTypeConfiguration().getJavaTypeRegistry()
				.resolveEntityTypeDescriptor( Document.class );
		instantiator = new EntityInstantiator() {
			@Override
			public Object instantiate() {
				return new Document( entityName );
			}

			@Override
			public boolean isInstance(Object object) {
				return object instanceof Document document && entityName.equals( document.getType() );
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
	public PropertyAccess resolvePropertyAccess(Property bootAttributeDescriptor) {
		return new DocumentPropertyAccess( bootAttributeDescriptor.getName(),
				bootAttributeDescriptor.getType().getReturnedClass() );
	}

	@Override
	public EntityInstantiator getInstantiator() {
		return instantiator;
	}

	@Override
	public ProxyFactory getProxyFactory() {
		return null;
	}

	@Override
	public JavaType<?> getMappedJavaType() {
		return javaType;
	}

	@Override
	public JavaType<?> getProxyJavaType() {
		return null;
	}

	@Override
	public void visitEntityNameResolvers(Consumer<EntityNameResolver> consumer) {
		consumer.accept( ENTITY_NAME_RESOLVER );
	}
}

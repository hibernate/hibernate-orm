package org.hibernate.metamodel.internal;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.Set;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.MappingException;
import org.hibernate.boot.registry.selector.spi.StrategySelector;
import org.hibernate.bytecode.spi.BytecodeProvider;
import org.hibernate.cfg.CheckHandling;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.RepresentationMode;
import org.hibernate.metamodel.spi.EntityInstantiator;
import org.hibernate.metamodel.spi.EntityRepresentationStrategy;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.accessor.MultiValueReader;
import org.hibernate.accessor.MultiValueWriter;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.property.access.spi.PropertyAccess;
import org.hibernate.property.access.spi.PropertyAccessorService;
import org.hibernate.property.access.spi.PropertyAccessStrategyResolver;
import org.hibernate.property.access.spi.SetterFieldImpl;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.ProxyFactory;
import org.hibernate.type.CompositeType;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.CompositeTypeImplementor;

import static java.lang.reflect.Modifier.isFinal;
import static org.hibernate.engine.internal.ManagedTypeHelper.isPersistentAttributeInterceptableType;
import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;
import static org.hibernate.internal.util.ReflectHelper.getMethod;
import static org.hibernate.metamodel.internal.PropertyAccessHelper.accessContainer;
import static org.hibernate.metamodel.internal.PropertyAccessHelper.propertyAccessStrategy;
import static org.hibernate.property.access.internal.PropertyAccessLogging.PROPERTY_ACCESS_LOGGER;

/**
 * @author Steve Ebersole
 */
public class EntityRepresentationStrategyPojoStandard implements EntityRepresentationStrategy {
	private final PropertyAccessStrategyResolver propertyAccessStrategyResolver;

	private final JavaType<?> mappedJtd;
	private final JavaType<?> proxyJtd;

	private final boolean isBytecodeEnhanced;

	private final @Nullable MultiValueReader multiValueReader;
	private final @Nullable MultiValueWriter multiValueWriter;
	private final @Nullable Supplier<MultiValueWriter> collectionSkippingWriter;
	private final ProxyFactory proxyFactory;
	private final EntityInstantiator instantiator;

	private final String identifierPropertyName;
	private final PropertyAccess identifierPropertyAccess;
	private final Map<String, PropertyAccess> propertyAccessMap;
	private final EmbeddableRepresentationStrategyPojo mapsIdRepresentationStrategy;

	public EntityRepresentationStrategyPojoStandard(
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull EntityPersister runtimeDescriptor,
			@Nonnull RuntimeModelCreationContext creationContext) {
		propertyAccessStrategyResolver = creationContext.getServiceRegistry().requireService( PropertyAccessStrategyResolver.class );
		final var registry = creationContext.getTypeConfiguration().getJavaTypeRegistry();

		final var mappedJavaType = bootDescriptor.getMappedClass();
		mappedJtd = registry.resolveEntityTypeDescriptor( mappedJavaType );

		final var proxyJavaType = bootDescriptor.getProxyInterface();
		proxyJtd = proxyJavaType != null ? registry.resolveDescriptor( proxyJavaType ) : null;

		isBytecodeEnhanced = isPersistentAttributeInterceptableType( mappedJavaType );

		final var strategySelector =
				creationContext.getServiceRegistry()
						.getService( StrategySelector.class );

		final var identifierProperty = bootDescriptor.getIdentifierProperty();
		final var propertyAccessorService = creationContext.getServiceRegistry()
				.requireService( PropertyAccessorService.class );

		if ( identifierProperty == null ) {
			identifierPropertyName = null;
			identifierPropertyAccess = null;

			if ( bootDescriptor.getIdentifier() instanceof Component descriptorIdentifierComponent ) {
				final var identifierMapper = bootDescriptor.getIdentifierMapper();
				mapsIdRepresentationStrategy = new EmbeddableRepresentationStrategyPojo(
						identifierMapper == null ? descriptorIdentifierComponent : identifierMapper,
						() -> {
							final var type =
									(CompositeTypeImplementor)
											bootDescriptor.getIdentifierMapper().getType();
							return type.getMappingModelPart().getEmbeddableTypeDescriptor();
						},
						// we currently do not support custom instantiators for identifiers
						null,
						null,
						creationContext
				);
			}
			else {
				mapsIdRepresentationStrategy = null;
			}
		}
		else {
			mapsIdRepresentationStrategy = null;
			identifierPropertyName = identifierProperty.getName();
			identifierPropertyAccess = makePropertyAccess( propertyAccessorService, identifierProperty, strategySelector );
		}

		final var bytecodeProvider =
				creationContext.getBytecodeProvider();

		proxyFactory = resolveProxyFactory(
				bootDescriptor,
				runtimeDescriptor,
				proxyJtd,
				bytecodeProvider,
				creationContext
		);

		propertyAccessMap = buildPropertyAccessMap(
				propertyAccessorService, bootDescriptor, strategySelector,
				creationContext.getSessionFactoryOptions().getFinalPersistentFieldsHandling()
		);
		final List<Property> propertyClosure = bootDescriptor.getPropertyClosure();
		final var multiValuePropertyAccesses = new ArrayList<PropertyAccess>( propertyClosure.size() );
		for ( Property property : propertyClosure ) {
			multiValuePropertyAccesses.add( propertyAccessMap.get( property.getName() ) );
		}
		final var multiValueAccessors = PropertyAccessHelper.buildMultiValueAccessors(
				propertyAccessorService.hibernateAccessorFactory(),
				mappedJtd.getJavaTypeClass(),
				multiValuePropertyAccesses
		);
		multiValueReader = multiValueAccessors.reader();
		multiValueWriter = multiValueAccessors.writer();
		collectionSkippingWriter = multiValueWriter == null ? null : PropertyAccessHelper.prepareCollectionSkippingWriter(
				propertyAccessorService,
				mappedJtd.getJavaTypeClass(),
				propertyClosure,
				multiValuePropertyAccesses
		);

		instantiator = determineInstantiator( bootDescriptor, runtimeDescriptor );
	}

	@Nullable
	private ProxyFactory resolveProxyFactory(
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull EntityPersister entityPersister,
			@Nullable JavaType<?> proxyJavaType,
			@Nonnull BytecodeProvider bytecodeProvider,
			@Nonnull RuntimeModelCreationContext creationContext) {
		if ( entityPersister.isAbstract() && bootDescriptor.isConcreteProxy() && !bootDescriptor.getMappedClass().isSealed() ) {
			// For abstract non-sealed @ConcreteProxy entities, we still need to create a ProxyFactory
			// to support lazy associations. Even though the entity class is abstract,
			// ByteBuddy can create a proxy subclass. When the proxy is initialized,
			// it will resolve to the correct concrete type based on the discriminator.
			// Without bytecode enhancement, lazy associations require a proxy to avoid
			// eager loading. Note: Sealed classes cannot have proxies created at runtime,
			// so they are excluded from this path.
			if ( proxyJavaType != null && entityPersister.isLazy() ) {
				return createProxyFactory( bootDescriptor, bytecodeProvider, creationContext );
			}
			return null;
		}
		else if ( entityPersister.getBytecodeEnhancementMetadata().isEnhancedForLazyLoading()
				&& bootDescriptor.getRootClass() == bootDescriptor
				&& !bootDescriptor.hasSubclasses() ) {
			// the entity is bytecode enhanced for lazy loading
			// and is not part of an inheritance hierarchy,
			// so no need for a ProxyFactory
			return null;
		}
		else if ( proxyJavaType != null && entityPersister.isLazy() && !bootDescriptor.getMappedClass().isSealed() ) {
			// Create proxy factory for lazy entities, but exclude sealed classes
			// as ByteBuddy cannot create runtime subclasses of sealed classes
			return createProxyFactory( bootDescriptor, bytecodeProvider, creationContext );
		}
		else {
			return null;
		}
	}

	@Nonnull
	private Map<String, PropertyAccess> buildPropertyAccessMap(
			@Nonnull PropertyAccessorService propertyAccessorService,
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull StrategySelector strategySelector,
			@Nonnull CheckHandling finalFieldsHandling) {
		final Map<String, PropertyAccess> propertyAccessMap = new LinkedHashMap<>();
		var finalFields = new ArrayList<String>();
		for ( var property : bootDescriptor.getAllPropertyClosure() ) {
			var propertyAccess = makePropertyAccess( propertyAccessorService, property, strategySelector );
			propertyAccessMap.put( property.getName(), propertyAccess );
			if ( propertyAccess.getSetter() instanceof SetterFieldImpl setter
					&& isFinal( setter.getField().getModifiers() ) ) {
				finalFields.add( property.getName() );
			}
		}
		if ( identifierPropertyAccess != null
				&& identifierPropertyAccess.getSetter() instanceof SetterFieldImpl setter
				&& isFinal( setter.getField().getModifiers() ) ) {
			finalFields.add( setter.getPropertyName() );
		}
		warnOnFinalFields( finalFields, finalFieldsHandling );
		return propertyAccessMap;
	}

	private void warnOnFinalFields(@Nonnull List<String> finalFields, @Nonnull CheckHandling handling) {
		if ( handling == CheckHandling.IGNORE || finalFields.isEmpty() ) {
			return;
		}
		if ( handling == CheckHandling.ERROR ) {
			throw new MappingException( String.format(
					"Persistent fields %s in entity class '%s' are declared 'final'",
					finalFields, mappedJtd.getTypeName()
			) );
		}
		PROPERTY_ACCESS_LOGGER.finalPersistentFields(
				finalFields, "entity", mappedJtd.getTypeName(),
				MappingSettings.FINAL_PERSISTENT_FIELDS
		);
	}

	/*
	 * Used by Hibernate Reactive
	 */
	@Nonnull
	protected EntityInstantiator determineInstantiator(
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull EntityPersister persister) {
		final var accessorService = persister.getFactory().getServiceRegistry()
				.requireService( PropertyAccessorService.class );
		return new EntityInstantiatorPojoStandard(
				persister, bootDescriptor, mappedJtd, accessorService.hibernateAccessorFactory() );
	}

	@Nullable
	private ProxyFactory createProxyFactory(
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull BytecodeProvider bytecodeProvider,
			@Nonnull RuntimeModelCreationContext creationContext) {

		final var mappedClass = mappedJtd.getJavaTypeClass();
		final var proxyInterface = proxyJtd == null ? null : proxyJtd.getJavaTypeClass();

		final var proxyInterfaces = proxyInterfaces( bootDescriptor, proxyInterface, mappedClass );

		final var clazz = bootDescriptor.getMappedClass();
		final Method idGetterMethod;
		final Method idSetterMethod;
		try {
			for ( var property : bootDescriptor.getProperties() ) {
				validateGetterSetterMethodProxyability( "Getter",
						property.getGetter( clazz, propertyAccessStrategyResolver,
							creationContext.getServiceRegistry().requireService( PropertyAccessorService.class ) ).getMethod() );
				validateGetterSetterMethodProxyability( "Setter",
						property.getSetter( clazz, propertyAccessStrategyResolver,
							creationContext.getServiceRegistry().requireService( PropertyAccessorService.class ) ).getMethod() );
			}
			if ( identifierPropertyAccess != null ) {
				idGetterMethod = identifierPropertyAccess.getGetter().getMethod();
				idSetterMethod = identifierPropertyAccess.getSetter().getMethod();
				validateGetterSetterMethodProxyability( "Getter", idGetterMethod );
				validateGetterSetterMethodProxyability( "Setter", idSetterMethod );
			}
			else {
				idGetterMethod = null;
				idSetterMethod = null;
			}
		}
		catch (HibernateException he) {
			CORE_LOGGER.unableToCreateProxyFactory( clazz.getName(), he );
			return null;
		}

		final var proxyGetIdentifierMethod =
				idGetterMethod == null || proxyInterface == null ? null
						: getMethod( proxyInterface, idGetterMethod );
		final var proxySetIdentifierMethod =
				idSetterMethod == null || proxyInterface == null ? null
						: getMethod( proxyInterface, idSetterMethod );

		return instantiateProxyFactory(
				bootDescriptor,
				bytecodeProvider,
				creationContext,
				proxyGetIdentifierMethod,
				proxySetIdentifierMethod,
				mappedClass,
				proxyInterfaces
		);
	}

	@Nonnull
	private static Set<Class<?>> proxyInterfaces(
			@Nonnull PersistentClass bootDescriptor,
			@Nullable Class<?> proxyInterface,
			@Nonnull Class<?> mappedClass) {
		// HHH-17578 - We need to preserve the order of the interfaces to ensure
		// that the most general @Proxy declared interface at the top of a class
		// hierarchy will be used first when a HibernateProxy decides what it
		// should implement.

		final Set<Class<?>> proxyInterfaces = new LinkedHashSet<>();

		if ( proxyInterface != null && ! mappedClass.equals( proxyInterface ) ) {
			if ( ! proxyInterface.isInterface() ) {
				throw new MappingException( "proxy must be either an interface, or the class itself: "
											+ bootDescriptor.getEntityName() );
			}
			proxyInterfaces.add( proxyInterface );
		}

		if ( mappedClass.isInterface() ) {
			proxyInterfaces.add( mappedClass );
		}

		for ( var subclass : bootDescriptor.getSubclasses() ) {
			final var subclassProxy = subclass.getProxyInterface();
			final var subclassClass = subclass.getMappedClass();
			if ( subclassProxy != null && !subclassClass.equals( subclassProxy ) ) {
				if ( !subclassProxy.isInterface() ) {
					throw new MappingException( "proxy must be either an interface, or the class itself: "
												+ subclass.getEntityName() );
				}
				proxyInterfaces.add( subclassProxy );
			}
		}

		proxyInterfaces.add( HibernateProxy.class );

		return proxyInterfaces;
	}

	@Nullable
	private static ProxyFactory instantiateProxyFactory(
			@Nonnull PersistentClass bootDescriptor,
			@Nonnull BytecodeProvider bytecodeProvider,
			@Nonnull RuntimeModelCreationContext creationContext,
			@Nullable Method proxyGetIdentifierMethod,
			@Nullable Method proxySetIdentifierMethod,
			@Nonnull Class<?> mappedClass,
			@Nonnull Set<Class<?>> proxyInterfaces) {
		final String entityName = bootDescriptor.getEntityName();
		if ( isMissingProxyableConstructor( mappedClass, entityName ) && proxyInterfaces.size() <= 1 ) {
			return new InaccessibleConstructorProxyFactory( entityName );
		}

		final var proxyFactory =
				bytecodeProvider.getProxyFactoryFactory()
						.buildProxyFactory();
		try {
			proxyFactory.postInstantiate(
					entityName,
					mappedClass,
					proxyInterfaces,
					proxyGetIdentifierMethod,
					proxySetIdentifierMethod,
					bootDescriptor.hasEmbeddedIdentifier()
							? (CompositeType) bootDescriptor.getIdentifier().getType()
							: null
			);
		}
		catch (HibernateException he) {
			CORE_LOGGER.unableToCreateProxyFactory( entityName, he );
			return null;
		}
		return proxyFactory;
	}

	private static boolean isMissingProxyableConstructor(@Nonnull Class<?> mappedClass, @Nonnull String entityName) {
		// We do not support proxying inner (non-static) classes...
		if ( mappedClass.getEnclosingClass() != null ) {
			if ( !Modifier.isStatic(  mappedClass.getModifiers() ) ) {
				return true;
			}
		}

		try {
			var ctor = mappedClass.getDeclaredConstructor();
			if ( Modifier.isPrivate( ctor.getModifiers() ) ) {
				return true;
			}
		}
		catch (NoSuchMethodException e) {
			return true;
		}

		return false;
	}

	@Nonnull
	private PropertyAccess makePropertyAccess(
			@Nonnull PropertyAccessorService propertyAccessorService,
			@Nonnull Property bootAttributeDescriptor,
			@Nonnull StrategySelector strategySelector) {
		final var mappedClass = mappedJtd.getJavaTypeClass();
		final String descriptorName = bootAttributeDescriptor.getName();
		final var strategy = propertyAccessStrategy( bootAttributeDescriptor, mappedClass, strategySelector, propertyAccessStrategyResolver );
		if ( strategy == null ) {
			throw new HibernateException(
					String.format(
							Locale.ROOT,
							"Could not resolve PropertyAccess for attribute `%s#%s`",
							mappedJtd.getTypeName(),
							descriptorName
					)
			);
		}
		return strategy.buildPropertyAccess(
				propertyAccessorService,
				accessContainer( bootAttributeDescriptor, mappedClass ),
				descriptorName,
				true
		);
	}

	@Override
	@Nonnull
	public RepresentationMode getMode() {
		return RepresentationMode.POJO;
	}

	@Override
	public @Nullable MultiValueReader getMultiValueReader() {
		return multiValueReader;
	}

	@Override
	public @Nullable MultiValueWriter getMultiValueWriter() {
		return multiValueWriter;
	}

	@Override
	public @Nullable MultiValueWriter getCollectionSkippingWriter() {
		return collectionSkippingWriter == null ? null : collectionSkippingWriter.get();
	}

	@Override
	@Nonnull
	public EntityInstantiator getInstantiator() {
		return instantiator;
	}

	@Override
	@Nullable
	public ProxyFactory getProxyFactory() {
		return proxyFactory;
	}

	@Override
	public boolean isBytecodeEnhanced() {
		return isBytecodeEnhanced;
	}

	@Override
	@Nonnull
	public JavaType<?> getMappedJavaType() {
		return mappedJtd;
	}

	@Override
	@Nullable
	public JavaType<?> getProxyJavaType() {
		return proxyJtd;
	}

	@Override
	@Nullable
	public PropertyAccess resolvePropertyAccess(@Nonnull Property bootAttributeDescriptor) {
		if ( bootAttributeDescriptor.getName().equals( identifierPropertyName ) ) {
			return identifierPropertyAccess;
		}
		else {
			final var propertyAccess = propertyAccessMap.get( bootAttributeDescriptor.getName() );
			if ( propertyAccess != null ) {
				return propertyAccess;
			}
			else if ( mapsIdRepresentationStrategy != null ) {
				return mapsIdRepresentationStrategy.resolvePropertyAccess( bootAttributeDescriptor );
			}
			else {
				return null;
			}
		}
	}


	private static void validateGetterSetterMethodProxyability(@Nonnull String getterOrSetter, @Nullable Method method ) {
		if ( method != null && isFinal( method.getModifiers() ) ) {
			throw new HibernateException(
					String.format(
							"%s methods of lazy classes cannot be final: %s#%s",
							getterOrSetter,
							method.getDeclaringClass().getName(),
							method.getName()
					)
			);
		}
	}
}

package org.hibernate.orm.test.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.orm.test.proxy.classloading.CatalogedItem;
import org.hibernate.orm.test.proxy.classloading.Item;
import org.hibernate.orm.test.proxy.classloading.RestrictedEntity;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.ProxyConfiguration;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyInterceptor;
import org.hibernate.proxy.pojo.bytebuddy.ByteBuddyProxyHelper;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.pool.TypePool;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proxy classes generated for direct method calls, independently of a {@code SessionFactory}:
 * the cases in which they must keep the interceptor dispatch, and the class loading
 * environments they must link in.
 */
@Jira("https://hibernate.atlassian.net/browse/HHH-21402")
public class DirectProxyMethodCallGenerationTest {

	private static final Class<?>[] PROXY_INTERFACES = { HibernateProxy.class };
	private static final String BYTE_BUDDY_PROXY_PACKAGE = "org.hibernate.proxy.pojo.bytebuddy.";

	private final ByteBuddyProxyHelper proxyHelper = new ByteBuddyProxyHelper( new ByteBuddyState() );

	@Test
	void publicMethodIsCalledDirectly() throws Exception {
		final RecordingInterceptor interceptor = new RecordingInterceptor( new Shelf() );
		final Shelf shelf = (Shelf) proxyFor( proxyHelper.buildProxy( Shelf.class, PROXY_INTERFACES ), interceptor );

		assertThat( shelf.describe() ).isEqualTo( "shelf without label" );
		assertThat( interceptor.interceptedMethods ).isEmpty();
	}

	@Test
	void methodsSpecializedFromGenericSuperclassKeepInterceptorDispatch() throws Exception {
		final RecordingInterceptor interceptor = new RecordingInterceptor( new Shelf() );
		final Shelf shelf = (Shelf) proxyFor( proxyHelper.buildProxy( Shelf.class, PROXY_INTERFACES ), interceptor );

		shelf.setLabel( "Science fiction" );

		assertThat( shelf.getLabel() ).isEqualTo( "Science fiction" );
		assertThat( interceptor.interceptedMethods ).containsExactly( "setLabel", "getLabel" );
	}

	@Test
	void aheadOfTimeProxyCallsDirectlyAndKeepsInterceptorDispatchForSpecializedMethods() throws Exception {
		final RecordingInterceptor interceptor = new RecordingInterceptor( new AheadOfTimeShelf() );
		final AheadOfTimeShelf shelf =
				(AheadOfTimeShelf) proxyFor( buildAheadOfTimeProxy( AheadOfTimeShelf.class ), interceptor );

		shelf.setLabel( "Poetry" );

		assertThat( shelf.describe() ).isEqualTo( "shelf labeled Poetry" );
		assertThat( shelf.getLabel() ).isEqualTo( "Poetry" );
		assertThat( interceptor.interceptedMethods ).containsExactly( "setLabel", "getLabel" );
	}

	@Test
	void overridableMethodCalledFromConstructorBeforeInterceptorIsSet() throws Exception {
		final Class<?> proxyClass = proxyHelper.buildProxy( SelfDescribing.class, PROXY_INTERFACES );
		final SelfDescribing proxy = (SelfDescribing) proxyClass.getDeclaredConstructor().newInstance();

		assertThat( proxy.descriptionAtConstruction() ).isNull();

		final RecordingInterceptor interceptor = new RecordingInterceptor( new SelfDescribing() );
		( (ProxyConfiguration) proxy ).$$_hibernate_set_interceptor( interceptor );
		assertThat( proxy.describe() ).isEqualTo( "self describing" );
		assertThat( interceptor.interceptedMethods ).isEmpty();
	}

	@Test
	void byteBuddyInterceptorProvidesInitializedEntityForDirectCalls() {
		final Shelf shelf = new Shelf();
		final ByteBuddyInterceptor interceptor = new ByteBuddyInterceptor(
				Shelf.class.getName(), Shelf.class, PROXY_INTERFACES, 1L, null, null, null, null, false );

		assertThat( interceptor.getTargetForDirectCall( "describe" ) ).isNull();
		interceptor.setImplementation( shelf );
		assertThat( interceptor.getTargetForDirectCall( "describe" ) ).isSameAs( shelf );
	}

	@Test
	void subclassOfByteBuddyInterceptorKeepsInterception() throws Exception {
		final ByteBuddyInterceptor interceptor = new ByteBuddyInterceptor(
				Shelf.class.getName(), Shelf.class, PROXY_INTERFACES, 1L, null, null, null, null, false ) {
			@Override
			public Object intercept(Object proxy, Method method, Object[] args) throws Throwable {
				final Object result = super.intercept( proxy, method, args );
				return method.getName().equals( "describe" ) ? "intercepted " + result : result;
			}
		};
		interceptor.setImplementation( new Shelf() );
		final Shelf shelf = (Shelf) proxyFor( proxyHelper.buildProxy( Shelf.class, PROXY_INTERFACES ), interceptor );

		assertThat( interceptor.getTargetForDirectCall( "describe" ) ).isNull();
		assertThat( shelf.describe() ).isEqualTo( "intercepted shelf without label" );
	}

	/**
	 * A superclass and an entity with the same package name, but defined by different class loaders,
	 * belong to different runtime packages: the proxy may not invoke protected or package-private
	 * methods of the superclass on the entity.
	 */
	@Test
	void nonPublicMethodsInheritedFromAnotherRuntimePackageKeepInterceptorDispatch() throws Throwable {
		final ClassLoader superclassLoader = new ChildFirstClassLoader(
				getClass().getClassLoader(), Set.of( Item.class.getName() ), name -> false );
		final ClassLoader entityLoader = new ChildFirstClassLoader(
				superclassLoader, Set.of( CatalogedItem.class.getName() ), name -> false );
		final Class<?> entityClass = entityLoader.loadClass( CatalogedItem.class.getName() );
		final RecordingInterceptor interceptor =
				new RecordingInterceptor( entityClass.getDeclaredConstructor().newInstance() );
		final Object proxy = proxyFor( proxyHelper.buildProxy( entityClass, PROXY_INTERFACES ), interceptor );

		assertThat( invokeDeclared( proxy, "protectedName" ) ).isEqualTo( "protected" );
		assertThat( invokeDeclared( proxy, "packagePrivateName" ) ).isEqualTo( "package-private" );
		assertThat( interceptor.interceptedMethods ).containsExactly( "protectedName", "packagePrivateName" );
		assertThat( invokeDeclared( proxy, "publicName" ) ).isEqualTo( "public" );
		assertThat( interceptor.interceptedMethods ).hasSize( 2 );
	}

	/**
	 * In environments such as OSGi, the class loader of an entity may only see the contracts
	 * of {@link ProxyConfiguration} which the generated proxy class refers to.
	 */
	@Test
	void proxyLinksWithoutAccessToByteBuddyProxyPackage() throws Throwable {
		final ClassLoader entityLoader = new ChildFirstClassLoader(
				getClass().getClassLoader(),
				Set.of( RestrictedEntity.class.getName() ),
				name -> name.startsWith( BYTE_BUDDY_PROXY_PACKAGE )
		);
		final Class<?> entityClass = entityLoader.loadClass( RestrictedEntity.class.getName() );
		final RecordingInterceptor interceptor =
				new RecordingInterceptor( entityClass.getDeclaredConstructor().newInstance() );
		final Object proxy = proxyFor( proxyHelper.buildProxy( entityClass, PROXY_INTERFACES ), interceptor );

		assertThat( invokeDeclared( proxy, "describe" ) ).isEqualTo( "restricted" );
		assertThat( interceptor.interceptedMethods ).isEmpty();
	}

	private Class<?> buildAheadOfTimeProxy(Class<?> entityClass) throws IllegalAccessException {
		final TypePool typePool = TypePool.Default.of( entityClass.getClassLoader() );
		final TypeDescription entityType = typePool.describe( entityClass.getName() ).resolve();
		final TypeDescription proxyInterface = typePool.describe( HibernateProxy.class.getName() ).resolve();
		final var lookup = MethodHandles.privateLookupIn( entityClass, MethodHandles.lookup() );
		return proxyHelper.buildUnloadedProxy( typePool, entityType, List.of( proxyInterface ) )
				.load( entityClass.getClassLoader(), ClassLoadingStrategy.UsingLookup.of( lookup ) )
				.getLoaded();
	}

	private static Object proxyFor(Class<?> proxyClass, ProxyConfiguration.Interceptor interceptor)
			throws ReflectiveOperationException {
		final Object proxy = proxyClass.getDeclaredConstructor().newInstance();
		( (ProxyConfiguration) proxy ).$$_hibernate_set_interceptor( interceptor );
		return proxy;
	}

	private static Object invokeDeclared(Object proxy, String methodName) throws Throwable {
		final Method method = proxy.getClass().getDeclaredMethod( methodName );
		method.setAccessible( true );
		try {
			return method.invoke( proxy );
		}
		catch (InvocationTargetException exception) {
			throw exception.getCause();
		}
	}

	/**
	 * Allows every direct call and records the calls it intercepts.
	 */
	private static final class RecordingInterceptor implements ProxyConfiguration.Interceptor {
		private final Object target;
		private final List<String> interceptedMethods = new ArrayList<>();

		private RecordingInterceptor(Object target) {
			this.target = target;
		}

		@Override
		public Object intercept(Object instance, Method method, Object[] arguments) throws Throwable {
			interceptedMethods.add( method.getName() );
			method.setAccessible( true );
			try {
				return method.invoke( target, arguments );
			}
			catch (InvocationTargetException exception) {
				throw exception.getCause();
			}
		}

		@Override
		public Object getTargetForDirectCall(String methodName) {
			return target;
		}
	}

	/**
	 * Defines the given classes itself from the class files its parent sees, and hides
	 * the classes matching a predicate.
	 */
	private static final class ChildFirstClassLoader extends ClassLoader {
		private final Set<String> ownClassNames;
		private final Predicate<String> hiddenClassNames;

		private ChildFirstClassLoader(ClassLoader parent, Set<String> ownClassNames, Predicate<String> hiddenClassNames) {
			super( parent );
			this.ownClassNames = ownClassNames;
			this.hiddenClassNames = hiddenClassNames;
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			synchronized ( getClassLoadingLock( name ) ) {
				if ( ownClassNames.contains( name ) ) {
					final Class<?> loaded = findLoadedClass( name );
					return loaded != null ? loaded : defineOwnClass( name );
				}
				if ( hiddenClassNames.test( name ) ) {
					throw new ClassNotFoundException( name );
				}
				return super.loadClass( name, resolve );
			}
		}

		private Class<?> defineOwnClass(String name) {
			final byte[] classFile = readClassFile( name );
			return defineClass( name, classFile, 0, classFile.length );
		}

		private byte[] readClassFile(String name) {
			try ( InputStream classFile = getParent().getResourceAsStream( name.replace( '.', '/' ) + ".class" ) ) {
				return classFile.readAllBytes();
			}
			catch (IOException exception) {
				throw new UncheckedIOException( exception );
			}
		}
	}

	public static class Labeled<L> {
		private L label;

		public L getLabel() {
			return label;
		}

		public void setLabel(L label) {
			this.label = label;
		}

		public String describe() {
			return label == null ? "shelf without label" : "shelf labeled " + label;
		}
	}

	public static class Shelf extends Labeled<String> {
	}

	public static class AheadOfTimeShelf extends Labeled<String> {
	}

	public static class SelfDescribing {
		private final String descriptionAtConstruction;

		public SelfDescribing() {
			descriptionAtConstruction = describe();
		}

		public String describe() {
			return "self describing";
		}

		public final String descriptionAtConstruction() {
			return descriptionAtConstruction;
		}
	}
}

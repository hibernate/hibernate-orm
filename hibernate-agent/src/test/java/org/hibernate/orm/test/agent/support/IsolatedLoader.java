package org.hibernate.orm.test.agent.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/// A class loader which defines a test class and its nested classes itself, so
/// that a test decides when, and in which order, the JVM loads them. Everything
/// else, Hibernate included, comes from the parent.
///
/// The agent sees each class defined here as it would see a class of an application.
///
/// @author Steve Ebersole
public final class IsolatedLoader extends ClassLoader {
	static {
		registerAsParallelCapable();
	}

	private final String owner;
	private final String prefix;
	private final Map<String, byte[]> replacements = new ConcurrentHashMap<>();
	private final Set<String> additions = ConcurrentHashMap.newKeySet();
	private final Set<String> hiddenResources = ConcurrentHashMap.newKeySet();

	/// @param owner the test class whose nested classes are defined by this loader
	public IsolatedLoader(Class<?> owner) {
		super( owner.getClassLoader() );
		this.owner = owner.getName();
		this.prefix = owner.getName() + "$";
	}

	/// Defines a class from the given bytes when it is loaded, in place of the
	/// bytes found on the class path.
	public IsolatedLoader replace(Class<?> type, byte[] bytes) {
		replacements.put( type.getName(), bytes );
		return this;
	}

	/// Has this loader define a class which is not nested in the owner.
	public IsolatedLoader define(Class<?> type) {
		additions.add( type.getName() );
		return this;
	}

	/// Makes the class file of a class unavailable as a resource. The class can
	/// still be loaded, but nothing can read its bytes, as the enhancer does
	/// for the classes a class refers to.
	public IsolatedLoader hideResourceOf(Class<?> type) {
		hiddenResources.add( type.getName().replace( '.', '/' ) + ".class" );
		return this;
	}

	@Override
	public InputStream getResourceAsStream(String name) {
		return hiddenResources.contains( name ) ? null : super.getResourceAsStream( name );
	}

	/// Loads this loader's own definition of a class.
	public Class<?> load(Class<?> type) throws ClassNotFoundException {
		return loadClass( type.getName() );
	}

	@Override
	protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
		// nested classes and the class which declares them must come from one loader
		if ( !name.equals( owner ) && !name.startsWith( prefix ) && !additions.contains( name ) ) {
			return super.loadClass( name, resolve );
		}
		synchronized ( getClassLoadingLock( name ) ) {
			var type = findLoadedClass( name );
			if ( type == null ) {
				final byte[] bytes = bytes( name );
				type = defineClass( name, bytes, 0, bytes.length );
			}
			return type;
		}
	}

	private byte[] bytes(String name) throws ClassNotFoundException {
		final var replacement = replacements.get( name );
		if ( replacement != null ) {
			return replacement;
		}
		try ( var stream = getParent().getResourceAsStream( name.replace( '.', '/' ) + ".class" ) ) {
			if ( stream == null ) {
				throw new ClassNotFoundException( name );
			}
			return stream.readAllBytes();
		}
		catch (IOException e) {
			throw new UncheckedIOException( e );
		}
	}
}

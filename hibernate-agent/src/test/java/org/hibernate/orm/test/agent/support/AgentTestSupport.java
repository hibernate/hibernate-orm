package org.hibernate.orm.test.agent.support;

import java.io.IOException;
import java.io.UncheckedIOException;

import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Type;
import net.bytebuddy.utility.OpenedClassReader;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.bytecode.enhance.spi.DefaultEnhancementModel;
import org.hibernate.bytecode.enhance.spi.EnhancementEnvironment;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;
import org.hibernate.bytecode.enhance.spi.EnhancementOptions;
import org.hibernate.bytecode.internal.BytecodeProviderInitiator;
import org.hibernate.testing.util.ServiceRegistryUtil;

import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO;
import static org.hibernate.cfg.StatisticsSettings.GENERATE_STATISTICS;

/// Helpers shared by the tests of the agent.
///
/// @author Steve Ebersole
public final class AgentTestSupport {
	private AgentTestSupport() {
	}

	/// Builds a `SessionFactory` from the given classes of a class loader, and
	/// runs a scenario defined by that same loader against it.
	///
	/// @param managedClasses the annotated classes, as loaded by the test class;
	///                       the loader's own definitions of them are used
	public static String run(IsolatedLoader loader, Class<? extends Scenario> scenario, Class<?>... managedClasses)
			throws Exception {
		final var instance = (Scenario) loader.load( scenario ).getDeclaredConstructor().newInstance();
		try ( var bootstrap = new BootstrapServiceRegistryBuilder().applyClassLoader( loader ).build();
				var registry = ServiceRegistryUtil.serviceRegistryBuilder( bootstrap )
						.applySetting( HBM2DDL_AUTO, "create-drop" )
						.applySetting( GENERATE_STATISTICS, true )
						.build() ) {
			final var sources = new MetadataSources( registry );
			for ( var managedClass : managedClasses ) {
				sources.addAnnotatedClass( loader.load( managedClass ) );
			}
			try ( var factory = sources.buildMetadata().buildSessionFactory() ) {
				return instance.run( factory );
			}
		}
	}

	/// The bytes of a class as found on the class path.
	public static byte[] bytesOf(Class<?> type) {
		try ( var stream = type.getClassLoader().getResourceAsStream( type.getName().replace( '.', '/' ) + ".class" ) ) {
			return stream.readAllBytes();
		}
		catch (IOException e) {
			throw new UncheckedIOException( e );
		}
	}

	/// The bytes of a class as build-time enhancement by the running Hibernate would leave them.
	public static byte[] enhancedBytesOf(Class<?> type) {
		try ( var session = BytecodeProviderInitiator.buildDefaultBytecodeProvider().createEnhancementSession(
				new DefaultEnhancementModel(),
				EnhancementEnvironment.forClassLoader( type.getClassLoader() ) ) ) {
			final byte[] enhanced = session.createEnhancer( EnhancementOptions.of( true, true, false ) )
					.enhance( type.getName(), bytesOf( type ) );
			if ( enhanced == null ) {
				throw new IllegalStateException( type.getName() + " was not enhanced" );
			}
			return enhanced;
		}
	}

	/// The bytes of a class as build-time enhancement by another version of Hibernate would leave them.
	public static byte[] bytesEnhancedByAnotherVersion(Class<?> type) {
		final var reader = OpenedClassReader.of( enhancedBytesOf( type ) );
		final var writer = new ClassWriter( reader, 0 );
		final var infoDescriptor = Type.getDescriptor( EnhancementInfo.class );
		reader.accept(
				new ClassVisitor( OpenedClassReader.ASM_API, writer ) {
					@Override
					public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
						final var visitor = super.visitAnnotation( descriptor, visible );
						if ( !infoDescriptor.equals( descriptor ) ) {
							return visitor;
						}
						return new AnnotationVisitor( OpenedClassReader.ASM_API, visitor ) {
							@Override
							public void visit(String name, Object value) {
								super.visit( name, "version".equals( name ) ? "1.2.3.Other" : value );
							}
						};
					}
				},
				0
		);
		return writer.toByteArray();
	}
}

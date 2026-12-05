package org.hibernate.orm.test.type.temporal.preservation;

import java.io.StringWriter;
import java.io.File;
import java.lang.module.ModuleFinder;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import jakarta.persistence.Entity;
import org.jboss.jandex.Index;
import org.jboss.jandex.Indexer;
import javax.tools.ToolProvider;
import org.hibernate.annotations.TimeZoneAdjustment;
import static org.assertj.core.api.Assertions.assertThat;

/// Real independently compiled packages/modules share the API loader, but never
/// fixture Class/Package/Module identity. No annotation or JVM state is mutated.
///
/// @author Steve Ebersole
final class TemporalPreservationRealm implements AutoCloseable {
	enum Kind {
		NAMED, AUTOMATIC, UNNAMED
	}

	final ClassLoader loader;
	final Module module;
	final Path output;
	final Kind kind;

	private TemporalPreservationRealm( ClassLoader loader, Module module, Path output, Kind kind ) {
		this.loader = loader;
		this.module = module;
		this.output = output;
		this.kind = kind;
	}

	static TemporalPreservationRealm create( Path root, Kind kind, String moduleAnnotations, Map<String, String> sources )
			throws Exception {
		final var input = Files.createDirectories( root.resolve( "src" ) );
		final var output = Files.createDirectories( root.resolve( "classes" ) );
		final var files = new ArrayList<String>();
		final var packages = new TreeSet<String>();
		for ( var entry : sources.entrySet() ) {
			final String name = entry.getKey();
			final int dot = name.lastIndexOf( '.' );
			final String pkg = name.substring( 0, dot );
			packages.add( pkg );
			final var file = input.resolve( name.replace( '.', '/' ) + ".java" );
			Files.createDirectories( file.getParent() );
			Files.writeString( file,
					entry.getValue().replace( " public class ", "\n/// Generated declaration fixture.\n/// @author Steve Ebersole\npublic class " ) );
			files.add( file.toString() );
		}
		if ( kind == Kind.NAMED ) {
			final var file = input.resolve( "module-info.java" );
			Files.writeString( file,
					imports() + "/// Declaration defaults.\n/// @author Steve Ebersole\n" + moduleAnnotations
							+ "\nmodule temporal.fixture {\n"
							+ String.join( "\n",
									packages.stream().map( p -> "exports " + p + "; opens " + p + ";" ).toList() )
							+ "\n}" );
			files.add( file.toString() );
		}
		final String classpath = String.join( File.pathSeparator,
				Path.of( TimeZoneAdjustment.class.getProtectionDomain().getCodeSource().getLocation().toURI() )
						.toString(),
				Path.of( Entity.class.getProtectionDomain().getCodeSource().getLocation().toURI() )
						.toString() );
		final var options = new ArrayList<>(
				List.of( "-proc:none", "-classpath", classpath, "-d", output.toString() ) );
		if ( kind == Kind.NAMED ) {
			options.addAll( List.of( "--add-reads", "temporal.fixture=ALL-UNNAMED" ) );
		}
		options.addAll( files );
		final var compiler = ToolProvider.getSystemJavaCompiler();
		assertThat( compiler ).as( "fixture compiler" ).isNotNull();
		final var errors = new StringWriter();
		try ( var manager = compiler.getStandardFileManager( null, null, null ) ) {
			var units = manager.getJavaFileObjectsFromStrings( files );
			options.removeAll( files );
			assertThat( compiler.getTask( errors, manager, null, options, null, units ).call() ).as( errors.toString() ).isTrue();
		}
		final var parent = TemporalPreservationRealm.class.getClassLoader();
		if ( kind == Kind.UNNAMED ) {
			final var loader = new URLClassLoader( new URL[] { output.toUri().toURL() }, parent );
			return new TemporalPreservationRealm( loader, loader.getUnnamedModule(), output, kind );
		}
		Path modulePath = output;
		if ( kind == Kind.AUTOMATIC ) {
			modulePath = root.resolve( "fixture.jar" );
			final var manifest = new Manifest();
			manifest.getMainAttributes().putValue( "Manifest-Version", "1.0" );
			manifest.getMainAttributes().putValue( "Automatic-Module-Name", "temporal.fixture" );
			try ( var jar = new JarOutputStream( Files.newOutputStream( modulePath ), manifest );
					var paths = Files.walk( output ) ) {
				for ( var file : paths.filter( Files::isRegularFile ).toList() ) {
					jar.putNextEntry( new JarEntry( output.relativize( file ).toString().replace( '\\', '/' ) ) );
					Files.copy( file, jar );
					jar.closeEntry();
				}
			}
		}
		final var configuration = ModuleLayer.boot().configuration().resolve( ModuleFinder.of( modulePath ),
				ModuleFinder.of(), Set.of( "temporal.fixture" ) );
		final var controller = ModuleLayer.defineModulesWithOneLoader( configuration, List.of( ModuleLayer.boot() ),
				parent );
		final var module = controller.layer().findModule( "temporal.fixture" ).orElseThrow();
		controller.addReads( module, TimeZoneAdjustment.class.getModule() );
		controller.addReads( module, Entity.class.getModule() );
		return new TemporalPreservationRealm( controller.layer().findLoader( "temporal.fixture" ), module, output, kind );
	}

	Class<?> entity( String name ) throws Exception {
		return Class.forName( name, true, loader );
	}

	@Override
	public void close() throws Exception {
		if ( loader instanceof URLClassLoader urls ) {
			urls.close();
		}
	}

	Index index() throws Exception {
		var indexer = new Indexer();
		try ( var paths = Files.walk( output ) ) {
			for ( var path : paths.filter( file -> file.toString().endsWith( ".class" ) ).toList() ) {
				try ( var input = Files.newInputStream( path ) ) {
					indexer.index( input );
				}
			}
		}
		return indexer.complete();
	}

	static String imports() {
		return """
				import jakarta.persistence.Entity;
				import jakarta.persistence.AttributeConverter;
				import jakarta.persistence.Convert;
				import jakarta.persistence.Id;
				import jakarta.persistence.Table;
				import jakarta.persistence.MappedSuperclass;
				import jakarta.persistence.Embeddable;
				import jakarta.persistence.Embedded;
				import jakarta.persistence.Access;
				import jakarta.persistence.AccessType;
				import java.time.ZonedDateTime;
				import java.time.OffsetTime;
				import java.time.OffsetDateTime;
				import org.hibernate.annotations.TemporalPreservationPolicy;
				import org.hibernate.annotations.TimeZoneRepresentation;
				import org.hibernate.annotations.TimeZoneAdjustment;
				""";
	}

	static String entitySource(String pkg, String name, String annotations, String members) {
		return "package " + pkg + ";\n" + imports() + "\n@Entity(name=\"" + name + "\") @Table(name=\"temporal_" + name + "\") " + annotations
				+ " public class " + name + " { @Id public int id; " + members + " }";
	}

	static String packageSource(String pkg, String annotations) {
		return "/// Package defaults.\n/// @author Steve Ebersole\n" + annotations + "\npackage " + pkg + ";\n" + imports();
	}
}

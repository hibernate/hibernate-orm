package org.hibernate.processor.ksp;

import com.google.devtools.ksp.impl.KotlinSymbolProcessing;
import com.google.devtools.ksp.processing.KSPJvmConfig;
import com.google.devtools.ksp.processing.KSPLogger;
import com.google.devtools.ksp.processing.SymbolProcessorProvider;
import com.google.devtools.ksp.symbol.KSNode;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Runs KSP2 in-process on a set of Kotlin sources, the way the KSP Gradle plugin would,
 * so that tests can inspect the generated files without a Gradle build.
 */
final class KspCompilation {

	record Result(KotlinSymbolProcessing.ExitCode exitCode, Map<String, String> generatedFiles, List<String> messages) {

		String generatedJava(String qualifiedName) {
			final var path = qualifiedName.replace( '.', '/' ) + ".java";
			final var content = generatedFiles.get( path );
			if ( content == null ) {
				throw new AssertionError( "No generated file " + path + ", only " + generatedFiles.keySet()
						+ "\n" + String.join( "\n", messages ) );
			}
			return content;
		}

		List<String> errors() {
			return messages.stream().filter( message -> message.startsWith( "ERROR" ) ).toList();
		}

		List<String> warnings() {
			return messages.stream().filter( message -> message.startsWith( "WARN" ) ).toList();
		}
	}

	private final Path workingDirectory;
	private final Map<String, String> kotlinSources = new TreeMap<>();
	private final Map<String, String> processorOptions = new TreeMap<>();

	KspCompilation(Path workingDirectory) {
		this.workingDirectory = workingDirectory;
	}

	KspCompilation source(String relativePath, String content) {
		kotlinSources.put( relativePath, content );
		return this;
	}

	KspCompilation option(String key, String value) {
		processorOptions.put( key, value );
		return this;
	}

	Result run(SymbolProcessorProvider provider) {
		final var sourceRoot = workingDirectory.resolve( "src" );
		final var outputBase = workingDirectory.resolve( "out" );
		writeSources( sourceRoot );
		final var messages = new ArrayList<String>();
		final var config = configuration( sourceRoot, outputBase );
		final var exitCode = new KotlinSymbolProcessing( config, List.of( provider ), collectingLogger( messages ) ).execute();
		return new Result( exitCode, readGeneratedFiles( outputBase ), messages );
	}

	private KSPJvmConfig configuration(Path sourceRoot, Path outputBase) {
		final var builder = new KSPJvmConfig.Builder();
		builder.setModuleName( "main" );
		builder.setSourceRoots( List.of( sourceRoot.toFile() ) );
		builder.setJavaSourceRoots( List.of() );
		builder.setCommonSourceRoots( List.of() );
		builder.setLibraries( testClasspath() );
		builder.setFriends( List.of() );
		builder.setProcessorOptions( processorOptions );
		builder.setProjectBaseDir( workingDirectory.toFile() );
		builder.setOutputBaseDir( outputBase.toFile() );
		builder.setCachesDir( workingDirectory.resolve( "caches" ).toFile() );
		builder.setClassOutputDir( outputBase.resolve( "classes" ).toFile() );
		builder.setKotlinOutputDir( outputBase.resolve( "kotlin" ).toFile() );
		builder.setJavaOutputDir( outputBase.resolve( "java" ).toFile() );
		builder.setResourceOutputDir( outputBase.resolve( "resources" ).toFile() );
		builder.setJdkHome( new File( System.getProperty( "java.home" ) ) );
		builder.setJvmTarget( "17" );
		builder.setLanguageVersion( "2.3" );
		builder.setApiVersion( "2.3" );
		return builder.build();
	}

	private static List<File> testClasspath() {
		return Arrays.stream( System.getProperty( "java.class.path" ).split( File.pathSeparator ) )
				.map( File::new )
				.filter( File::exists )
				.toList();
	}

	private void writeSources(Path sourceRoot) {
		kotlinSources.forEach( (relativePath, content) -> {
			try {
				final var file = sourceRoot.resolve( relativePath );
				Files.createDirectories( file.getParent() );
				Files.writeString( file, content, StandardCharsets.UTF_8 );
			}
			catch (IOException e) {
				throw new UncheckedIOException( e );
			}
		} );
	}

	private static Map<String, String> readGeneratedFiles(Path outputBase) {
		final var generated = new TreeMap<String, String>();
		for ( var kind : List.of( "java", "kotlin", "resources" ) ) {
			final var root = outputBase.resolve( kind );
			if ( Files.isDirectory( root ) ) {
				try (Stream<Path> files = Files.walk( root )) {
					files.filter( Files::isRegularFile ).forEach( file -> generated.put(
							root.relativize( file ).toString().replace( File.separatorChar, '/' ),
							readString( file )
					) );
				}
				catch (IOException e) {
					throw new UncheckedIOException( e );
				}
			}
		}
		return generated;
	}

	private static String readString(Path file) {
		try {
			return Files.readString( file, StandardCharsets.UTF_8 );
		}
		catch (IOException e) {
			throw new UncheckedIOException( e );
		}
	}

	private static KSPLogger collectingLogger(List<String> messages) {
		return new KSPLogger() {
			@Override
			public void logging(String message, KSNode symbol) {
				messages.add( "LOGGING " + message );
			}

			@Override
			public void info(String message, KSNode symbol) {
				messages.add( "INFO " + message );
			}

			@Override
			public void warn(String message, KSNode symbol) {
				messages.add( "WARN " + message + ( symbol == null ? "" : " at " + symbol.getLocation() ) );
			}

			@Override
			public void error(String message, KSNode symbol) {
				messages.add( "ERROR " + message + ( symbol == null ? "" : " at " + symbol.getLocation() ) );
			}

			@Override
			public void exception(Throwable exception) {
				final var stackTrace = new java.io.StringWriter();
				exception.printStackTrace( new java.io.PrintWriter( stackTrace ) );
				messages.add( "ERROR exception " + stackTrace );
			}
		};
	}
}

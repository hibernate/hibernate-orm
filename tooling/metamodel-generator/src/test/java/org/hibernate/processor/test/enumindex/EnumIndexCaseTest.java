package org.hibernate.processor.test.enumindex;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.ToolProvider;

import org.hibernate.processor.test.util.TestUtil;
import org.hibernate.processor.validation.MockSessionFactory;
import org.hibernate.processor.validation.ProcessorSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnumIndexCaseTest {
	@Test
	void generatesDistinctResourcesForCaseDistinctEnumValues(@TempDir Path temp) throws Exception {
		final var sources = compileEnums( temp, false );

		final var enumResources = new ArrayList<Path>();
		boolean foundKind = false;
		boolean foundReason = false;
		try ( var files = Files.walk( sources ) ) {
			for ( final var file : files.filter( Files::isRegularFile ).toList() ) {
				final var content = Files.readString( file ).strip();
				if ( content.startsWith( "example.Kind" ) ) {
					foundKind = true;
					enumResources.add( sources.relativize( file ) );
				}
				else if ( content.startsWith( "example.Reason" ) ) {
					foundReason = true;
					enumResources.add( sources.relativize( file ) );
				}
			}
		}

		assertTrue( foundKind, "The index should preserve the CONTENT entry" );
		assertTrue( foundReason, "The index should preserve the Content entry" );
		assertEquals(
				(long) enumResources.size(),
				enumResources.stream().map( path -> path.toString().toLowerCase( Locale.ROOT ) ).distinct().count(),
				() -> "Generated enum resource paths collide on a case-insensitive filesystem: " + enumResources
		);
	}

	@Test
	void resolvesEachIndexedSpellingAcrossCompilations(@TempDir Path temp) throws Exception {
		final var sources = compileEnums( temp, true );
		final var classes = temp.resolve( "classes" );
		try ( var files = Files.walk( sources ) ) {
			for ( final var file : files.filter( Files::isRegularFile )
					.filter( path -> !path.getFileName().toString().endsWith( ".java" ) ).toList() ) {
				final var target = classes.resolve( sources.relativize( file ) );
				Files.createDirectories( target.getParent() );
				Files.copy( file, target );
			}
		}

		inspectIndex( temp, factory -> {
			assertEquals( Set.of( "example.Kind" ), factory.getJpaMetamodel().getEnumTypesForValue( "CONTENT" ) );
			assertEquals( Set.of( "example.Reason" ), factory.getJpaMetamodel().getEnumTypesForValue( "Content" ) );
			assertEquals( Set.of( "example.Reason" ), factory.getJpaMetamodel().getEnumTypesForValue( "Reason.Content" ) );
			assertEquals(
					Set.of( "example.Reason" ),
					factory.getJpaMetamodel().getEnumTypesForValue( "example.Reason.Content" )
			);
			assertEquals(
					Set.of( "example.Kind", "example.Reason" ),
					factory.getJpaMetamodel().getEnumTypesForValue( "SHARED" )
			);
		} );
	}

	@Test
	void readsLegacyIndexWithoutAcceptingTheWrongCase(@TempDir Path temp) throws Exception {
		compileEnums( temp, false );
		final var legacy = Files.createDirectories( temp.resolve( "classes/entity/index" ) );
		Files.writeString( legacy.resolve( ".CONTENT" ), "example.Kind " );
		// On a case-sensitive filesystem, supply the same entry a legacy case-insensitive lookup could see.
		Files.writeString( legacy.resolve( ".Content" ), "example.Kind " );
		Files.writeString( legacy.resolve( ".Reason.CONTENT" ), "example.Reason " );
		inspectIndex( temp, factory -> {
			assertEquals( Set.of( "example.Kind" ), factory.getJpaMetamodel().getEnumTypesForValue( "CONTENT" ) );
			assertNull( factory.getJpaMetamodel().getEnumTypesForValue( "Content" ) );
			assertNull( factory.getJpaMetamodel().getEnumTypesForValue( "Reason.CONTENT" ) );
		} );
	}

	@Test
	void readsLegacySourceOutputIndex(@TempDir Path temp) throws Exception {
		compileEnums( temp, false );
		final var legacy = Files.createDirectories( temp.resolve( "legacy-sources/entity/index" ) );
		Files.writeString( legacy.resolve( ".CONTENT" ), "example.Kind " );
		Files.writeString( legacy.resolve( ".Content" ), "example.Kind " );
		inspectIndex( temp, factory -> {
			assertEquals( Set.of( "example.Kind" ), factory.getJpaMetamodel().getEnumTypesForValue( "CONTENT" ) );
			assertNull( factory.getJpaMetamodel().getEnumTypesForValue( "Content" ) );
		} );
	}

	private static Path compileEnums(Path temp, boolean sharedConstant) throws Exception {
		final var classes = Files.createDirectory( temp.resolve( "classes" ) );
		final var sources = Files.createDirectory( temp.resolve( "generated" ) );
		final var entity = Files.writeString( temp.resolve( "Sample.java" ), """
				package example;
				import jakarta.persistence.Entity;
				import jakarta.persistence.Id;
				@Entity
				public class Sample {
					@Id long id;
					Kind kind;
					Reason reason;
				}
				enum Kind { CONTENT%s }
				enum Reason { Content%s }
				""".formatted( sharedConstant ? ", SHARED" : "", sharedConstant ? ", SHARED" : "" ) );
		TestUtil.compile( classes.toFile(), sources.toFile(), new File[] { entity.toFile() } );
		return sources;
	}

	private static void inspectIndex(
			Path temp,
			Consumer<MockSessionFactory> assertions) throws Exception {
		final var probe = Files.writeString( temp.resolve( "Probe.java" ), "class Probe {}" );
		final var compiler = ToolProvider.getSystemJavaCompiler();
		try ( var manager = compiler.getStandardFileManager( null, null, null ) ) {
			final var task = compiler.getTask(
					null, manager, null,
					List.of( "-proc:only", "-s", Files.createDirectories( temp.resolve( "legacy-sources" ) ).toString(),
							"-classpath",
							temp.resolve( "classes" ) + File.pathSeparator + System.getProperty( "java.class.path" ) ),
					null, manager.getJavaFileObjects( probe )
			);
			task.setProcessors( List.of( new AbstractProcessor() {
				@Override
				public Set<String> getSupportedAnnotationTypes() {
					return Set.of( "*" );
				}

				@Override
				public SourceVersion getSupportedSourceVersion() {
					return SourceVersion.latestSupported();
				}

				@Override
				public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
					if ( !round.processingOver() ) {
						assertions.accept( ProcessorSessionFactory.create(
								processingEnv, new HashMap<>(), new HashMap<>(), true, null, null
						) );
					}
					return false;
				}
			} ) );
			assertTrue( task.call(), "Could not read the enum index in the dependent compilation" );
		}
	}
}

package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.CodeGenerator;
import com.google.devtools.ksp.processing.Dependencies;
import com.google.devtools.ksp.symbol.KSClassDeclaration;
import com.google.devtools.ksp.symbol.KSFile;

import javax.annotation.processing.Filer;
import javax.annotation.processing.FilerException;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.FileObject;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Routes generated sources and resources to KSP's {@link CodeGenerator}.
 * <p>
 * Outputs are registered as <em>aggregating</em>: a metamodel class depends not only on its
 * entity, but also on its superclasses, embeddables, and the persistence unit as a whole.
 * Reading resources is not supported; the processor then falls back to the class path.
 */
final class KspFiler implements Filer {

	private final CodeGenerator codeGenerator;
	private final Set<String> createdFiles = new HashSet<>();

	KspFiler(CodeGenerator codeGenerator) {
		this.codeGenerator = codeGenerator;
	}

	@Override
	public JavaFileObject createSourceFile(CharSequence name, Element... originatingElements) throws IOException {
		final var qualifiedName = withoutModulePrefix( name.toString() );
		registerNewFile( qualifiedName + ".java" );
		final int lastDot = qualifiedName.lastIndexOf( '.' );
		final var packageName = lastDot < 0 ? "" : qualifiedName.substring( 0, lastDot );
		final var simpleName = qualifiedName.substring( lastDot + 1 );
		final var dependencies = aggregatingDependencies( originatingElements );
		return new GeneratedFile(
				URI.create( "ksp:///" + qualifiedName.replace( '.', '/' ) + ".java" ),
				JavaFileObject.Kind.SOURCE,
				() -> codeGenerator.createNewFile( dependencies, packageName, simpleName, "java" )
		);
	}

	@Override
	public JavaFileObject createClassFile(CharSequence name, Element... originatingElements) throws IOException {
		throw new FilerException( "Generating class files is not supported with KSP: " + name );
	}

	@Override
	public FileObject createResource(
			JavaFileManager.Location location,
			CharSequence moduleAndPackage,
			CharSequence relativeName,
			Element... originatingElements) throws IOException {
		final var packageName = withoutModulePrefix( moduleAndPackage.toString() );
		final var path = packageName.isEmpty()
				? relativeName.toString()
				: packageName.replace( '.', '/' ) + '/' + relativeName;
		registerNewFile( path );
		final var dependencies = aggregatingDependencies( originatingElements );
		final int lastDot = path.lastIndexOf( '.' );
		final boolean hasExtension = lastDot > path.lastIndexOf( '/' );
		final var pathWithoutExtension = hasExtension ? path.substring( 0, lastDot ) : path;
		final var extension = hasExtension ? path.substring( lastDot + 1 ) : "";
		return new GeneratedFile(
				URI.create( "ksp:///" + path ),
				JavaFileObject.Kind.OTHER,
				() -> codeGenerator.createNewFileByPath( dependencies, pathWithoutExtension, extension )
		);
	}

	@Override
	public FileObject getResource(
			JavaFileManager.Location location,
			CharSequence moduleAndPackage,
			CharSequence relativeName) throws IOException {
		throw new FileNotFoundException( "Reading resources is not supported with KSP: " + relativeName );
	}

	private void registerNewFile(String path) throws FilerException {
		if ( !createdFiles.add( path ) ) {
			throw new FilerException( "Attempt to recreate a file: " + path );
		}
	}

	private static String withoutModulePrefix(String name) {
		final int slash = name.indexOf( '/' );
		return slash < 0 ? name : name.substring( slash + 1 );
	}

	private static Dependencies aggregatingDependencies(Element... originatingElements) {
		final var files = new LinkedHashSet<KSFile>();
		for ( var element : originatingElements ) {
			final var file = containingFile( element );
			if ( file != null ) {
				files.add( file );
			}
		}
		return new Dependencies( true, files.toArray( new KSFile[0] ) );
	}

	private static KSFile containingFile(Element element) {
		Element current = element;
		while ( current != null && !( current instanceof TypeElement ) ) {
			current = current.getEnclosingElement();
		}
		return current instanceof KspTypeElement type && type.node() instanceof KSClassDeclaration declaration
				? declaration.getContainingFile()
				: null;
	}

	private static final class GeneratedFile extends SimpleJavaFileObject {

		private final Supplier<OutputStream> output;

		GeneratedFile(URI uri, Kind kind, Supplier<OutputStream> output) {
			super( uri, kind );
			this.output = output;
		}

		@Override
		public OutputStream openOutputStream() {
			return output.get();
		}

		@Override
		public Writer openWriter() {
			return new OutputStreamWriter( openOutputStream(), StandardCharsets.UTF_8 );
		}
	}
}

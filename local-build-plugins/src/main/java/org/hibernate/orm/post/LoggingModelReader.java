package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;

import static org.jboss.jandex.DotName.createSimple;

/// Reads the logging declarations of compiled classes into a [LoggingModel].
///
/// Works from a Jandex index only.  The JBoss Logging annotations have class
/// retention, which Jandex indexes.  A member which the source omitted is
/// absent from the index, so an omitted `@Message(id)` is distinguishable from
/// an explicit `Message.INHERIT`.
///
/// @author Steve Ebersole
public final class LoggingModelReader {
	public static final DotName SUB_SYSTEM = createSimple( "org.hibernate.internal.log.SubSystemLogging" );
	public static final DotName MESSAGE_ID_BLOCK = createSimple( "org.hibernate.internal.log.MessageIdBlock" );
	public static final DotName MESSAGE_LOGGER = createSimple( "org.jboss.logging.annotations.MessageLogger" );
	public static final DotName MESSAGE_BUNDLE = createSimple( "org.jboss.logging.annotations.MessageBundle" );
	public static final DotName VALID_ID_RANGE = createSimple( "org.jboss.logging.annotations.ValidIdRange" );
	public static final DotName VALID_ID_RANGES = createSimple( "org.jboss.logging.annotations.ValidIdRanges" );
	public static final DotName MESSAGE = createSimple( "org.jboss.logging.annotations.Message" );
	private static final DotName DEPRECATED = DotName.createSimple( "java.lang.Deprecated" );

	private LoggingModelReader() {
	}

	/// Reads every type in the index which carries logging metadata.
	///
	/// @param artifactResolver names the module declaring a type, for diagnostics
	public static LoggingModel read(IndexView index, Function<ClassInfo, String> artifactResolver) {
		final Map<DotName, ClassInfo> types = new TreeMap<>();
		for ( DotName annotation : List.of( SUB_SYSTEM, MESSAGE_ID_BLOCK, MESSAGE_LOGGER, MESSAGE_BUNDLE, VALID_ID_RANGE, VALID_ID_RANGES ) ) {
			collectTypes( index.getAnnotations( annotation ), types );
		}
		for ( AnnotationInstance usage : index.getAnnotations( MESSAGE ) ) {
			if ( usage.target().kind() == AnnotationTarget.Kind.METHOD ) {
				final ClassInfo declaringClass = usage.target().asMethod().declaringClass();
				types.put( declaringClass.name(), declaringClass );
			}
		}

		final List<LoggingModel.Declaration> declarations = new ArrayList<>();
		for ( ClassInfo type : types.values() ) {
			declarations.add( readDeclaration( type, artifactResolver.apply( type ) ) );
		}
		return new LoggingModel( declarations );
	}

	private static void collectTypes(Collection<AnnotationInstance> usages, Map<DotName, ClassInfo> types) {
		for ( AnnotationInstance usage : usages ) {
			if ( usage.target().kind() == AnnotationTarget.Kind.CLASS ) {
				final ClassInfo type = usage.target().asClass();
				types.put( type.name(), type );
			}
		}
	}

	private static LoggingModel.Declaration readDeclaration(ClassInfo type, String artifact) {
		final AnnotationInstance subSystem = type.declaredAnnotation( SUB_SYSTEM );
		final AnnotationInstance block = type.declaredAnnotation( MESSAGE_ID_BLOCK );
		AnnotationInstance logger = type.declaredAnnotation( MESSAGE_LOGGER );
		if ( logger == null ) {
			logger = type.declaredAnnotation( MESSAGE_BUNDLE );
		}

		final List<LoggingModel.Range> directRanges = new ArrayList<>();
		final AnnotationInstance range = type.declaredAnnotation( VALID_ID_RANGE );
		if ( range != null ) {
			directRanges.add( readRange( range ) );
		}
		final AnnotationInstance ranges = type.declaredAnnotation( VALID_ID_RANGES );
		if ( ranges != null ) {
			for ( AnnotationInstance nested : ranges.value().asNestedArray() ) {
				directRanges.add( readRange( nested ) );
			}
		}

		final List<LoggingModel.Message> messages = type.methods().stream()
				.filter( (method) -> method.hasDeclaredAnnotation( MESSAGE ) )
				.sorted( Comparator.comparing( LoggingModelReader::signature ) )
				.map( (method) -> {
					final AnnotationValue id = method.declaredAnnotation( MESSAGE ).value( "id" );
					return new LoggingModel.Message(
							method.name(),
							signature( method ),
							id == null ? null : id.asInt(),
							method.hasDeclaredAnnotation( DEPRECATED )
					);
				} )
				.collect( Collectors.toList() );

		final AnnotationValue usage = subSystem == null ? null : subSystem.value( "usage" );
		final AnnotationValue related = subSystem == null ? null : subSystem.value( "related" );
		return new LoggingModel.Declaration(
				artifact,
				type.name().toString(),
				subSystem == null ? null : subSystem.value( "name" ).asString(),
				subSystem == null ? null : subSystem.value( "description" ).asString(),
				logger == null ? null : logger.value( "projectCode" ).asString(),
				block == null ? null : readRange( block ),
				directRanges,
				messages,
				usage == null ? null : usage.asString(),
				related == null ? List.of() : List.of( related.asStringArray() )
		);
	}

	private static LoggingModel.Range readRange(AnnotationInstance annotation) {
		// both annotations require min and max, except @ValidIdRange which defaults them
		final AnnotationValue min = annotation.value( "min" );
		final AnnotationValue max = annotation.value( "max" );
		return new LoggingModel.Range( min == null ? 1 : min.asInt(), max == null ? 999999 : max.asInt() );
	}

	private static String signature(MethodInfo method) {
		return method.name() + method.parameterTypes().stream()
				.map( (type) -> type.name().withoutPackagePrefix() )
				.collect( Collectors.joining( ", ", "(", ")" ) );
	}
}

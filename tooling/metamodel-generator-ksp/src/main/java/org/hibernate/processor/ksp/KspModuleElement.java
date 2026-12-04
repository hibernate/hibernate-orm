package org.hibernate.processor.ksp;

import com.google.devtools.ksp.symbol.KSNode;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ElementVisitor;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.Name;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * The unnamed module. Its packages are those of the source files being compiled, which is
 * where the processor looks for entities referenced by their unqualified name in queries.
 */
final class KspModuleElement extends AbstractKspElement implements ModuleElement {

	KspModuleElement(KspModel model) {
		super( model );
	}

	@Override
	KSNode node() {
		return null;
	}

	@Override
	public List<? extends Element> getEnclosedElements() {
		final var packageNames = new TreeSet<String>();
		for ( var file : toList( model.resolver().getAllFiles() ) ) {
			packageNames.add( file.getPackageName().asString() );
		}
		return packageNames.stream().map( name -> (Element) model.packageElement( name ) ).toList();
	}

	@Override
	public TypeMirror asType() {
		return KspNoType.MODULE;
	}

	@Override
	public ElementKind getKind() {
		return ElementKind.MODULE;
	}

	@Override
	public Set<Modifier> getModifiers() {
		return Set.of();
	}

	@Override
	public Name getQualifiedName() {
		return KspName.EMPTY;
	}

	@Override
	public Name getSimpleName() {
		return KspName.EMPTY;
	}

	@Override
	public boolean isOpen() {
		return true;
	}

	@Override
	public boolean isUnnamed() {
		return true;
	}

	@Override
	public Element getEnclosingElement() {
		return null;
	}

	@Override
	public List<? extends Directive> getDirectives() {
		return List.of();
	}

	@Override
	public List<? extends AnnotationMirror> getAnnotationMirrors() {
		return List.of();
	}

	@Override
	public <R, P> R accept(ElementVisitor<R, P> visitor, P parameter) {
		return visitor.visitModule( this, parameter );
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof KspModuleElement;
	}

	@Override
	public int hashCode() {
		return 0;
	}

	@Override
	public String toString() {
		return "unnamed module";
	}
}

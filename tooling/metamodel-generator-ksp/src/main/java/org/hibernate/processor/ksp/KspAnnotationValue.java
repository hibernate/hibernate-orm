package org.hibernate.processor.ksp;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.AnnotationValueVisitor;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;

import static java.util.stream.Collectors.joining;

/**
 * An annotation member value, holding the same kinds of objects javac does:
 * boxed primitives, strings, {@link TypeMirror}s for class literals,
 * {@link VariableElement}s for enum constants, {@link AnnotationMirror}s,
 * and lists of {@link AnnotationValue}s for arrays.
 */
record KspAnnotationValue(Object value) implements AnnotationValue {

	@Override
	public Object getValue() {
		return value;
	}

	@Override
	@SuppressWarnings("unchecked")
	public <R, P> R accept(AnnotationValueVisitor<R, P> visitor, P parameter) {
		if ( value instanceof String string ) {
			return visitor.visitString( string, parameter );
		}
		else if ( value instanceof Boolean bool ) {
			return visitor.visitBoolean( bool, parameter );
		}
		else if ( value instanceof Integer integer ) {
			return visitor.visitInt( integer, parameter );
		}
		else if ( value instanceof Long longValue ) {
			return visitor.visitLong( longValue, parameter );
		}
		else if ( value instanceof Short shortValue ) {
			return visitor.visitShort( shortValue, parameter );
		}
		else if ( value instanceof Byte byteValue ) {
			return visitor.visitByte( byteValue, parameter );
		}
		else if ( value instanceof Character character ) {
			return visitor.visitChar( character, parameter );
		}
		else if ( value instanceof Float floatValue ) {
			return visitor.visitFloat( floatValue, parameter );
		}
		else if ( value instanceof Double doubleValue ) {
			return visitor.visitDouble( doubleValue, parameter );
		}
		else if ( value instanceof TypeMirror type ) {
			return visitor.visitType( type, parameter );
		}
		else if ( value instanceof VariableElement enumConstant ) {
			return visitor.visitEnumConstant( enumConstant, parameter );
		}
		else if ( value instanceof AnnotationMirror annotation ) {
			return visitor.visitAnnotation( annotation, parameter );
		}
		else if ( value instanceof List<?> list ) {
			return visitor.visitArray( (List<? extends AnnotationValue>) list, parameter );
		}
		else {
			return visitor.visitUnknown( this, parameter );
		}
	}

	@Override
	public String toString() {
		if ( value instanceof String string ) {
			return '"' + string.replace( "\\", "\\\\" ).replace( "\"", "\\\"" ) + '"';
		}
		else if ( value instanceof Character character ) {
			return "'" + character + "'";
		}
		else if ( value instanceof Long longValue ) {
			return longValue + "L";
		}
		else if ( value instanceof Float floatValue ) {
			return floatValue + "f";
		}
		else if ( value instanceof TypeMirror type ) {
			return type + ".class";
		}
		else if ( value instanceof VariableElement enumConstant ) {
			return enumConstant.getEnclosingElement() + "." + enumConstant.getSimpleName();
		}
		else if ( value instanceof List<?> list ) {
			return list.stream().map( Object::toString ).collect( joining( ", ", "{", "}" ) );
		}
		else {
			return String.valueOf( value );
		}
	}
}

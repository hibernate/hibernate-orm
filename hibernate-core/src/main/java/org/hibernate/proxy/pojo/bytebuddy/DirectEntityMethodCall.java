package org.hibernate.proxy.pojo.bytebuddy;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.hibernate.proxy.ProxyConfiguration;

import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDefinition;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.scaffold.InstrumentedType;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.implementation.bytecode.ByteCodeAppender;
import net.bytebuddy.implementation.bytecode.assign.TypeCasting;
import net.bytebuddy.implementation.bytecode.member.MethodReturn;
import net.bytebuddy.implementation.bytecode.member.MethodVariableAccess;
import net.bytebuddy.jar.asm.Label;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;

/**
 * Implements a method of a class-based proxy by calling the loaded entity directly,
 * and falls back to the {@linkplain ProxyConfiguration.InterceptorDispatcher interceptor}
 * whenever {@link ByteBuddyInterceptor#getTargetForDirectCall(String)} declines.
 * <p>
 * The direct call avoids {@link java.lang.reflect.Method#invoke} and the argument array of
 * the interceptor path. Whether a call may bypass the interceptor depends on the mapping
 * of the entity, but the proxy class must not: one proxy class serves every
 * {@code SessionFactory}, and it may have been generated at build time. The interceptor
 * therefore takes this decision at runtime, and the generated code only covers the
 * methods which the JVM lets the proxy invoke on the entity.
 *
 * @see ByteBuddyProxyHelper
 */
final class DirectEntityMethodCall implements Implementation {

	private static final String INTERCEPTOR_DESCRIPTOR = Type.getDescriptor( ProxyConfiguration.Interceptor.class );
	private static final String BYTE_BUDDY_INTERCEPTOR = Type.getInternalName( ByteBuddyInterceptor.class );
	private static final String GET_TARGET_FOR_DIRECT_CALL = "getTargetForDirectCall";
	private static final String GET_TARGET_FOR_DIRECT_CALL_DESCRIPTOR =
			Type.getMethodDescriptor( Type.getType( Object.class ), Type.getType( String.class ) );
	private static final String REPLACE_TARGET_BY_PROXY = "replaceTargetByProxy";
	private static final String REPLACE_TARGET_BY_PROXY_DESCRIPTOR = Type.getMethodDescriptor(
			Type.getType( Object.class ),
			Type.getType( Object.class ),
			Type.getType( Object.class ),
			Type.getType( Object.class )
	);
	private static final String HIBERNATE_METHOD_PREFIX = "$$_hibernate_";
	private static final TypeDescription OBJECT = TypeDescription.ForLoadedType.of( Object.class );
	/**
	 * The operand stack holds at most the return value, the entity and the proxy when the
	 * direct call returns, or the interceptor and the method name before it.
	 */
	private static final int MINIMAL_OPERAND_STACK_SIZE = 3;

	private final Implementation interceptorDispatch;

	DirectEntityMethodCall(Implementation interceptorDispatch) {
		this.interceptorDispatch = interceptorDispatch;
	}

	@Override
	public InstrumentedType prepare(InstrumentedType instrumentedType) {
		return interceptorDispatch.prepare( instrumentedType );
	}

	@Override
	public ByteCodeAppender appender(Target implementationTarget) {
		final ByteCodeAppender interceptorDispatchAppender = interceptorDispatch.appender( implementationTarget );
		final TypeDescription entityType = implementationTarget.getInstrumentedType().getSuperClass().asErasure();
		return (methodVisitor, implementationContext, instrumentedMethod) -> {
			if ( !isDirectlyCallable( instrumentedMethod, entityType ) ) {
				return interceptorDispatchAppender.apply( methodVisitor, implementationContext, instrumentedMethod );
			}
			final Label interceptorDispatchLabel = new Label();
			final ByteCodeAppender.Size directCallSize = appendDirectCall(
					methodVisitor, implementationContext, instrumentedMethod, entityType, interceptorDispatchLabel );
			appendInterceptorDispatchEntry( methodVisitor, implementationContext, instrumentedMethod, interceptorDispatchLabel );
			return directCallSize.merge(
					interceptorDispatchAppender.apply( methodVisitor, implementationContext, instrumentedMethod ) );
		};
	}

	/**
	 * Whether the proxy may forward the given method to the entity without the interceptor,
	 * provided {@link ByteBuddyInterceptor#getTargetForDirectCall(String)} agrees at runtime.
	 * <p>
	 * {@link org.hibernate.proxy.pojo.BasicLazyInitializer} answers some methods itself,
	 * recognizing them by name and number of arguments only. Non-public methods are only
	 * accessible from the proxy if they belong to the package of the entity.
	 */
	private static boolean isDirectlyCallable(MethodDescription method, TypeDescription entityType) {
		return !method.isStatic()
				&& !isAnsweredByLazyInitializer( method )
				&& !method.getInternalName().startsWith( HIBERNATE_METHOD_PREFIX )
				&& isAccessibleOnEntity( method, entityType );
	}

	private static boolean isAnsweredByLazyInitializer(MethodDescription method) {
		final String name = method.getInternalName();
		return switch ( method.getParameters().size() ) {
			case 0 -> name.equals( "hashCode" ) || name.equals( "writeReplace" )
					|| name.equals( "getHibernateLazyInitializer" );
			case 1 -> name.equals( "equals" );
			default -> false;
		};
	}

	private static boolean isAccessibleOnEntity(MethodDescription method, TypeDescription entityType) {
		return method.isPublic()
				|| !method.isPrivate()
						&& Objects.equals( method.getDeclaringType().asErasure().getPackage(), entityType.getPackage() );
	}

	/**
	 * Calls the method on the entity if the interceptor provides it, and returns the result.
	 * Otherwise, jumps to the label with the declined value on the operand stack.
	 */
	private static ByteCodeAppender.Size appendDirectCall(
			MethodVisitor methodVisitor,
			Context implementationContext,
			MethodDescription instrumentedMethod,
			TypeDescription entityType,
			Label interceptorDispatchLabel) {
		final int entitySlot = instrumentedMethod.getStackSize();
		appendTargetLookup( methodVisitor, implementationContext, instrumentedMethod, interceptorDispatchLabel );
		methodVisitor.visitTypeInsn( Opcodes.CHECKCAST, entityType.getInternalName() );
		methodVisitor.visitVarInsn( Opcodes.ASTORE, entitySlot );
		methodVisitor.visitVarInsn( Opcodes.ALOAD, entitySlot );
		MethodVariableAccess.allArgumentsOf( instrumentedMethod ).apply( methodVisitor, implementationContext );
		methodVisitor.visitMethodInsn(
				Opcodes.INVOKEVIRTUAL,
				entityType.getInternalName(),
				instrumentedMethod.getInternalName(),
				instrumentedMethod.getDescriptor(),
				false
		);
		appendReturn( methodVisitor, implementationContext, instrumentedMethod, entitySlot );
		return new ByteCodeAppender.Size(
				Math.max( MINIMAL_OPERAND_STACK_SIZE, instrumentedMethod.getStackSize() ),
				entitySlot + 1
		);
	}

	private static void appendTargetLookup(
			MethodVisitor methodVisitor,
			Context implementationContext,
			MethodDescription instrumentedMethod,
			Label interceptorDispatchLabel) {
		methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
		methodVisitor.visitFieldInsn(
				Opcodes.GETFIELD,
				implementationContext.getInstrumentedType().getInternalName(),
				ProxyConfiguration.INTERCEPTOR_FIELD_NAME,
				INTERCEPTOR_DESCRIPTOR
		);
		methodVisitor.visitInsn( Opcodes.DUP );
		methodVisitor.visitTypeInsn( Opcodes.INSTANCEOF, BYTE_BUDDY_INTERCEPTOR );
		methodVisitor.visitJumpInsn( Opcodes.IFEQ, interceptorDispatchLabel );
		methodVisitor.visitTypeInsn( Opcodes.CHECKCAST, BYTE_BUDDY_INTERCEPTOR );
		methodVisitor.visitLdcInsn( instrumentedMethod.getInternalName() );
		methodVisitor.visitMethodInsn(
				Opcodes.INVOKEVIRTUAL,
				BYTE_BUDDY_INTERCEPTOR,
				GET_TARGET_FOR_DIRECT_CALL,
				GET_TARGET_FOR_DIRECT_CALL_DESCRIPTOR,
				false
		);
		methodVisitor.visitInsn( Opcodes.DUP );
		methodVisitor.visitJumpInsn( Opcodes.IFNULL, interceptorDispatchLabel );
	}

	/**
	 * Returns the result of the direct call, replacing the entity by the proxy where
	 * {@link ByteBuddyInterceptor} would.
	 */
	private static void appendReturn(
			MethodVisitor methodVisitor,
			Context implementationContext,
			MethodDescription instrumentedMethod,
			int entitySlot) {
		final TypeDescription returnType = instrumentedMethod.getReturnType().asErasure();
		if ( mayReturnEntity( returnType ) ) {
			methodVisitor.visitVarInsn( Opcodes.ALOAD, entitySlot );
			methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
			methodVisitor.visitMethodInsn(
					Opcodes.INVOKESTATIC,
					BYTE_BUDDY_INTERCEPTOR,
					REPLACE_TARGET_BY_PROXY,
					REPLACE_TARGET_BY_PROXY_DESCRIPTOR,
					false
			);
			TypeCasting.to( returnType ).apply( methodVisitor, implementationContext );
		}
		MethodReturn.of( returnType ).apply( methodVisitor, implementationContext );
	}

	private static boolean mayReturnEntity(TypeDescription returnType) {
		return !returnType.isPrimitive() && !returnType.isArray();
	}

	/**
	 * Drops the declined value and continues with the regular interceptor dispatch,
	 * which expects an empty operand stack and the method arguments as local variables.
	 */
	private static void appendInterceptorDispatchEntry(
			MethodVisitor methodVisitor,
			Context implementationContext,
			MethodDescription instrumentedMethod,
			Label interceptorDispatchLabel) {
		methodVisitor.visitLabel( interceptorDispatchLabel );
		implementationContext.getFrameGeneration().full(
				methodVisitor,
				List.of( OBJECT ),
				argumentsWithThis( implementationContext, instrumentedMethod )
		);
		methodVisitor.visitInsn( Opcodes.POP );
	}

	private static List<TypeDefinition> argumentsWithThis(Context implementationContext, MethodDescription method) {
		final List<TypeDefinition> localVariables = new ArrayList<>( method.getParameters().size() + 1 );
		localVariables.add( implementationContext.getInstrumentedType() );
		localVariables.addAll( method.getParameters().asTypeList().asErasures() );
		return localVariables;
	}
}

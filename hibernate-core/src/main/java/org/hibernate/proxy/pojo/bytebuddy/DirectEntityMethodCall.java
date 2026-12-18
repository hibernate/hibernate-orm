package org.hibernate.proxy.pojo.bytebuddy;

import java.util.ArrayList;
import java.util.List;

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
 * whenever {@link ProxyConfiguration.Interceptor#getTargetForDirectCall(String)} declines.
 * <p>
 * The direct call avoids {@link java.lang.reflect.Method#invoke} and the argument array of
 * the interceptor path. Whether a call may bypass the interceptor depends on the mapping
 * of the entity, but the proxy class must not: one proxy class serves every
 * {@code SessionFactory}, and it may have been generated at build time. The interceptor
 * therefore takes this decision at runtime, and the generated code only covers a
 * conservative set of methods which the proxy can always invoke on the entity.
 * <p>
 * The generated code refers to {@link ProxyConfiguration} only, like the rest of the proxy class,
 * so that it links in environments where the entity sees no other package of Hibernate.
 *
 * @see ByteBuddyProxyHelper
 */
final class DirectEntityMethodCall implements Implementation {

	private static final String INTERCEPTOR_DESCRIPTOR = Type.getDescriptor( ProxyConfiguration.Interceptor.class );
	private static final String INTERCEPTOR = Type.getInternalName( ProxyConfiguration.Interceptor.class );
	private static final String PROXY_CONFIGURATION = Type.getInternalName( ProxyConfiguration.class );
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
	 * direct call returns, or two references to the interceptor before it.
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
			if ( !isDirectlyCallable( instrumentedMethod ) ) {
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
	 * provided {@link ProxyConfiguration.Interceptor#getTargetForDirectCall(String)} agrees at runtime.
	 * <p>
	 * {@link org.hibernate.proxy.pojo.BasicLazyInitializer} answers some methods itself,
	 * recognizing them by name and number of arguments only.
	 * Only public methods qualify: whether the proxy may access a protected or package-private
	 * method depends on the class loaders of the entity and its superclasses, which may differ
	 * from those seen when the proxy class is generated ahead of time.
	 * A method inherited from a generic superclass is erased differently in the entity
	 * than in the proxy, which specializes it, so it keeps the interceptor dispatch.
	 */
	private static boolean isDirectlyCallable(MethodDescription method) {
		return method.isPublic()
				&& !method.isStatic()
				&& !isAnsweredByLazyInitializer( method )
				&& !method.getInternalName().startsWith( HIBERNATE_METHOD_PREFIX )
				&& hasDescriptorOfDeclaration( method );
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

	private static boolean hasDescriptorOfDeclaration(MethodDescription method) {
		return method.getDescriptor().equals( method.asDefined().getDescriptor() );
	}

	/**
	 * Calls the method on the entity if the interceptor provides it, and returns the result.
	 * Otherwise, jumps to the label with {@code null} on the operand stack: the missing
	 * interceptor, before the constructor of the proxy has completed, or the declined target.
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
		methodVisitor.visitJumpInsn( Opcodes.IFNULL, interceptorDispatchLabel );
		methodVisitor.visitLdcInsn( instrumentedMethod.getInternalName() );
		methodVisitor.visitMethodInsn(
				Opcodes.INVOKEINTERFACE,
				INTERCEPTOR,
				GET_TARGET_FOR_DIRECT_CALL,
				GET_TARGET_FOR_DIRECT_CALL_DESCRIPTOR,
				true
		);
		methodVisitor.visitInsn( Opcodes.DUP );
		methodVisitor.visitJumpInsn( Opcodes.IFNULL, interceptorDispatchLabel );
	}

	/**
	 * Returns the result of the direct call, replacing the entity by the proxy where
	 * the interceptor would.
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
					PROXY_CONFIGURATION,
					REPLACE_TARGET_BY_PROXY,
					REPLACE_TARGET_BY_PROXY_DESCRIPTOR,
					true
			);
			TypeCasting.to( returnType ).apply( methodVisitor, implementationContext );
		}
		MethodReturn.of( returnType ).apply( methodVisitor, implementationContext );
	}

	private static boolean mayReturnEntity(TypeDescription returnType) {
		return !returnType.isPrimitive() && !returnType.isArray();
	}

	/**
	 * Drops the {@code null} and continues with the regular interceptor dispatch,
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

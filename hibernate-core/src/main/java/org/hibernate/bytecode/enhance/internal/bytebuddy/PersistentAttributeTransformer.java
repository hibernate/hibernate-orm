package org.hibernate.bytecode.enhance.internal.bytebuddy;

import org.hibernate.bytecode.enhance.spi.PersistentFieldAccessorNames;
import static java.util.Collections.emptyList;
import static net.bytebuddy.matcher.ElementMatchers.anyOf;
import static net.bytebuddy.matcher.ElementMatchers.nameStartsWith;
import static net.bytebuddy.matcher.ElementMatchers.not;
import static org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging.ENHANCEMENT_LOGGER;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.hibernate.bytecode.enhance.internal.bytebuddy.EnhancerImpl.AnnotatedFieldDescription;
import org.hibernate.bytecode.enhance.spi.EnhancementException;
import org.hibernate.bytecode.enhance.spi.EnhancerConstants;

import org.hibernate.annotations.Immutable;

import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.asm.ModifierAdjustment;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.modifier.ModifierContributor;
import net.bytebuddy.description.type.TypeDefinition;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.implementation.FieldAccessor;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.implementation.bytecode.ByteCodeAppender;
import net.bytebuddy.jar.asm.AnnotationVisitor;
import net.bytebuddy.jar.asm.FieldVisitor;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;
import net.bytebuddy.matcher.ElementMatcher.Junction;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.pool.TypePool;
import net.bytebuddy.utility.OpenedClassReader;

final class PersistentAttributeTransformer implements AsmVisitorWrapper.ForDeclaredMethods.MethodVisitorWrapper {

	private static final Junction<MethodDescription> NOT_HIBERNATE_GENERATED = not( nameStartsWith( "$$_hibernate_" ) );
	private static final String IMMUTABLE_DESCRIPTOR = Type.getDescriptor( Immutable.class );
	private static final Set<String> IMMUTABLE_BASIC_TYPES =
			Set.of( String.class.getName(), BigDecimal.class.getName(), BigInteger.class.getName() );
	private static final ModifierContributor.ForType REMOVE_FINAL_TYPE_MODIFIER = new ModifierContributor.ForType() {
		@Override
		public int getMask() {
			return EMPTY_MASK; // Do not add any modifier
		}

		@Override
		public int getRange() {
			return Opcodes.ACC_FINAL; // Remove the "final" modifier
		}

		@Override
		public boolean isDefault() {
			return false;
		}
	};
	private static final ModifierContributor.ForMethod REMOVE_FINAL_METHOD_MODIFIER = new ModifierContributor.ForMethod() {
		@Override
		public int getMask() {
			return EMPTY_MASK; // Do not add any modifier
		}

		@Override
		public int getRange() {
			return Opcodes.ACC_FINAL; // Remove the "final" modifier
		}

		@Override
		public boolean isDefault() {
			return false;
		}
	};
	private static final ModifierContributor.ForField REMOVE_PRIVATE_FINAL_MODIFIER = new ModifierContributor.ForField() {
		@Override
		public int getMask() {
			return EMPTY_MASK; // Do not add any modifier
		}

		@Override
		public int getRange() {
			return Opcodes.ACC_FINAL | Opcodes.ACC_PRIVATE; // Remove the "final" and "private" modifier
		}

		@Override
		public boolean isDefault() {
			return false;
		}
	};
	private static final ModifierContributor.ForMethod REMOVE_PRIVATE_MODIFIER = new ModifierContributor.ForMethod() {
		@Override
		public int getMask() {
			return EMPTY_MASK; // Do not add any modifier
		}

		@Override
		public int getRange() {
			return Opcodes.ACC_PRIVATE; // Remove the "private" modifier
		}

		@Override
		public boolean isDefault() {
			return false;
		}
	};

	private final TypeDescription managedCtClass;

	private final ByteBuddyEnhancementContext enhancementContext;

	private final TypePool classPool;

	private final AnnotatedFieldDescription[] enhancedFields;

	private final EnhancerImplConstants constants;

	private PersistentAttributeTransformer(
			TypeDescription managedCtClass,
			ByteBuddyEnhancementContext enhancementContext,
			TypePool classPool,
			AnnotatedFieldDescription[] enhancedFields,
			EnhancerImplConstants constants) {
		this.managedCtClass = managedCtClass;
		this.enhancementContext = enhancementContext;
		this.classPool = classPool;
		this.enhancedFields = enhancedFields;
		this.constants = constants;
	}

	public AnnotatedFieldDescription[] getEnhancedFields() {
		return enhancedFields;
	}

	public static PersistentAttributeTransformer collectPersistentFields(
			TypeDescription managedCtClass,
			ByteBuddyEnhancementContext enhancementContext,
			TypePool classPool,
			EnhancerImplConstants constants) {
		final List<AnnotatedFieldDescription> persistentFieldList = new ArrayList<>();
		// HHH-10646 Add fields inherited from @MappedSuperclass
		// HHH-10981 There is no need to do it for @MappedSuperclass
		// HHH-15505 This needs to be done first so that fields with the same name in the mappedsuperclass and entity are handled correctly
		if ( !enhancementContext.isMappedSuperclassClass( managedCtClass ) ) {
			persistentFieldList.addAll( collectInheritPersistentFields( managedCtClass, enhancementContext ) );
		}
		for ( var ctField : managedCtClass.getDeclaredFields() ) {
			// skip static fields and skip fields added by enhancement and  outer reference in inner classes
			if ( !ctField.getName().startsWith( "$$_hibernate_" )
				&& !"this$0".equals( ctField.getName() ) ) {
				final var annotatedField = new AnnotatedFieldDescription( enhancementContext, ctField );
				if ( !ctField.isStatic() && enhancementContext.isPersistentField( annotatedField ) ) {
					persistentFieldList.add( annotatedField );
				}
			}
		}

		checkAccessorNameCollisions( managedCtClass, enhancementContext );

		final var orderedFields =
				enhancementContext.order( persistentFieldList.toArray( new AnnotatedFieldDescription[0] ) );
		if ( ENHANCEMENT_LOGGER.isTraceEnabled() ) {
			ENHANCEMENT_LOGGER.persistentFieldsForEntity(
					managedCtClass.getName(),
					Arrays.toString( orderedFields )
			);
		}
		return new PersistentAttributeTransformer( managedCtClass, enhancementContext, classPool, orderedFields, constants );
	}

	/**
	 * The generated field readers and writers are named after the class declaring the
	 * field, without its package. Two classes of one hierarchy which share a simple name
	 * and each declare an enhanced field with the same name and type would therefore
	 * get the same accessor name, with one silently overriding the other.
	 */
	private static void checkAccessorNameCollisions(
			TypeDescription managedCtClass,
			ByteBuddyEnhancementContext enhancementContext) {
		final String simpleName = unqualify( managedCtClass.getName() );
		TypeDefinition superclass = managedCtClass.getSuperClass();
		while ( superclass != null && !superclass.represents( Object.class ) ) {
			if ( unqualify( superclass.asErasure().getName() ).equals( simpleName ) ) {
				for ( var field : managedCtClass.getDeclaredFields() ) {
					if ( isEnhanced( field, enhancementContext ) ) {
						for ( var superField : superclass.getDeclaredFields() ) {
							if ( superField.getName().equals( field.getName() )
									&& superField.getDescriptor().equals( field.getDescriptor() )
									&& isEnhanced( superField, enhancementContext ) ) {
								throw new EnhancementException( String.format(
										Locale.ROOT,
										"Classes [%s] and [%s] of one hierarchy have the same simple name and both declare"
												+ " the enhanced field [%s]: their generated accessors would collide",
										managedCtClass.getName(),
										superclass.asErasure().getName(),
										field.getName()
								) );
							}
						}
					}
				}
			}
			superclass = superclass.getSuperClass();
		}
	}

	private static boolean isEnhanced(FieldDescription field, ByteBuddyEnhancementContext enhancementContext) {
		return !field.isStatic()
			&& !field.getName().startsWith( "$$_hibernate_" )
			&& !"this$0".equals( field.getName() )
			&& enhancementContext.isPersistentField( new AnnotatedFieldDescription( enhancementContext, field ) );
	}

	private static String unqualify(String className) {
		return className.substring( className.lastIndexOf( '.' ) + 1 );
	}

	private static Collection<AnnotatedFieldDescription> collectInheritPersistentFields(
			TypeDefinition managedCtClass,
			ByteBuddyEnhancementContext enhancementContext) {
		if ( managedCtClass == null || managedCtClass.represents( Object.class ) ) {
			return emptyList();
		}
		final var managedCtSuperclass = managedCtClass.getSuperClass();
		// If managedCtSuperclass is null, managedCtClass can be either interface or module-info.
		// Interfaces are already filtered-out, and module-info does not have any fields to enhance
		// so we can safely return empty list.
		if ( managedCtSuperclass == null || enhancementContext.isEntityClass( managedCtSuperclass.asErasure() ) ) {
			return emptyList();
		}
		else if ( !enhancementContext.isMappedSuperclassClass( managedCtSuperclass.asErasure() ) ) {
			return collectInheritPersistentFields( managedCtSuperclass, enhancementContext );
		}

		ENHANCEMENT_LOGGER.foundMappedSuperclass( String.valueOf( managedCtSuperclass ) );

		final List<AnnotatedFieldDescription> persistentFieldList = new ArrayList<>();

		for ( var ctField : managedCtSuperclass.getDeclaredFields() ) {
			if ( !ctField.getName().startsWith( "$$_hibernate_" )
				&& !"this$0".equals( ctField.getName() ) ) {
				final var annotatedField = new AnnotatedFieldDescription( enhancementContext, ctField );
				if ( !ctField.isStatic() && enhancementContext.isPersistentField( annotatedField ) ) {
					persistentFieldList.add( annotatedField );
				}
			}
		}
		persistentFieldList.addAll( collectInheritPersistentFields( managedCtSuperclass, enhancementContext ) );
		return persistentFieldList;
	}

	@Override
	public MethodVisitor wrap(
			TypeDescription instrumentedType,
			MethodDescription instrumentedMethod,
			MethodVisitor methodVisitor,
			Implementation.Context implementationContext,
			TypePool typePool,
			int writerFlags,
			int readerFlags) {
		return new MethodVisitor( OpenedClassReader.ASM_API, methodVisitor ) {
			@Override
			public void visitFieldInsn(int opcode, String owner, String name, String desc) {
				final var enhancedField = getEnhancedField( owner, name, desc );
				if ( enhancedField != null ) {
					switch ( opcode ) {
						case Opcodes.GETFIELD:
							methodVisitor.visitMethodInsn(
									Opcodes.INVOKEVIRTUAL,
									owner,
									readerName( enhancedField ),
									"()" + desc,
									false
							);
							return;
						case Opcodes.PUTFIELD:
							if ( enhancedField.getFieldDescription().isFinal() ) {
								// Final fields will only be written to from the constructor,
								// so there's no point trying to replace final field writes with a method call.
								break;
							}
							methodVisitor.visitMethodInsn(
									Opcodes.INVOKEVIRTUAL,
									owner,
									writerName( enhancedField ),
									"(" + desc + ")V",
									false
							);
							return;
					}
				}
				super.visitFieldInsn( opcode, owner, name, desc );
			}
		};
	}

	static String readerName(AnnotatedFieldDescription field) {
		return PersistentFieldAccessorNames.readerName( field.getDeclaringType().asErasure().getName(), field.getName() );
	}

	static String writerName(AnnotatedFieldDescription field) {
		return PersistentFieldAccessorNames.writerName( field.getDeclaringType().asErasure().getName(), field.getName() );
	}

	private AnnotatedFieldDescription getEnhancedField(String owner, String name, String desc) {
		TypeDefinition declaringType = null;
		for ( var enhancedField : enhancedFields ) {
			if ( enhancedField.getName().equals( name )
					&& enhancedField.getDescriptor().equals( desc ) ) {
				if ( enhancedField.getDeclaringType().asErasure().getInternalName().equals( owner ) ) {
					return enhancedField;
				}
				if ( declaringType == null ) {
					// The bytecode may name a subclass as the owner of an inherited field.
					// Resolve the declaration first, including any field hiding along the way.
					final var resolution = classPool.describe( owner.replace( '/', '.' ) );
					if ( !resolution.isResolved() ) {
						return null;
					}
					declaringType = FieldAccessEnhancer.findFields( resolution.resolve(), name, desc )
							.getOnly().getDeclaringType();
				}
				if ( enhancedField.getDeclaringType().asErasure().equals( declaringType.asErasure() ) ) {
					return enhancedField;
				}
			}
		}
		return null;
	}

	DynamicType.Builder<?> applyTo(DynamicType.Builder<?> builder) {
		boolean compositeOwner = false;

		if ( enhancementContext.isEntityClass( managedCtClass )
				|| enhancementContext.isMappedSuperclassClass( managedCtClass ) ) {
			builder = builder.visit(
					new ModifierAdjustment()
							.withTypeModifiers( REMOVE_FINAL_TYPE_MODIFIER )
							.withMethodModifiers( NOT_HIBERNATE_GENERATED, REMOVE_FINAL_METHOD_MODIFIER )
			);
		}

		// Remove the private modifier from the constructor, which allows to create a better InstantiationOptimizer
		builder = builder.visit(
				new ModifierAdjustment().withConstructorModifiers(
						ElementMatchers.isDefaultConstructor(),
						REMOVE_PRIVATE_MODIFIER
				)
		);

		builder = builder.visit( new AsmVisitorWrapper.ForDeclaredMethods().invokable( NOT_HIBERNATE_GENERATED, this ) );
		// Remove the final modifier from all enhanced fields, because:
		// 1. We sometimes need to write to final fields when they are lazy.
		// 2. Those fields are already written to by Hibernate ORM through reflection anyway.
		// 3. The compiler already makes sure that final fields are not written to from the user's source code.
		final List<FieldDescription.InDefinedShape> enhancedFieldsAsDefined = new ArrayList<>();
		for ( var fieldDescription : enhancedFields ) {
			enhancedFieldsAsDefined.add( fieldDescription.asDefined() );
		}
		final List<FieldDescription.InDefinedShape> immutableFinalEnhancedFieldsAsDefined = new ArrayList<>();
		for ( var fieldDescription : enhancedFields ) {
			if ( fieldDescription.getFieldDescription().isFinal()
					&& isImmutableBasicType( fieldDescription.getFieldDescription().getType() ) ) {
				immutableFinalEnhancedFieldsAsDefined.add( fieldDescription.asDefined() );
			}
		}
		if ( !immutableFinalEnhancedFieldsAsDefined.isEmpty() ) {
			builder = builder.visit(
					new AsmVisitorWrapper.ForDeclaredFields()
							.field( anyOf( immutableFinalEnhancedFieldsAsDefined ),
									ImmutableAnnotationAppender.INSTANCE )
			);
		}
		// Replace the private modifier with package-private for all enhanced fields,
		// because our AccessOptimizer needs to get/set fields and can't use field reader/writer,
		// as reader/writer methods have different semantics
		builder = builder.visit(
				new ModifierAdjustment().withFieldModifiers(
						anyOf( enhancedFieldsAsDefined ),
						REMOVE_PRIVATE_FINAL_MODIFIER
				)
		);
		for ( var enhancedField : enhancedFields ) {
			builder = builder
					.defineMethod(
							readerName( enhancedField ),
							enhancedField.asDefined().getType().asErasure(),
							constants.modifierPUBLIC
					)
					.intercept( fieldReader( enhancedField ) );
			// In users code, final fields will only be written to from the constructor,
			// so there's no point trying to replace final field writes with a method call.
			if ( !enhancedField.getFieldDescription().isFinal() ) {
				builder = builder
						.defineMethod(
								writerName( enhancedField ),
								constants.TypeVoid,
								constants.modifierPUBLIC
						)
						.withParameter( enhancedField.asDefined().getType().asErasure() )
						.intercept( fieldWriter( enhancedField ) );
			}
			else if ( enhancementContext.isLazyLoadable( enhancedField ) ) {
				// However, for lazy-loadable final fields we need internally used "raw" writer method for
				// initialization of such fields, in case if they are not directly accessible from the entity.
				// Unlike regular "writer" method, no wrappers like dirty tracking or interceptors are required
				builder = builder
						.defineMethod(
								PersistentFieldAccessorNames.rawWriterName( enhancedField.getDeclaringType().asErasure().getName(), enhancedField.getName() ),
								constants.TypeVoid,
								constants.modifierPUBLIC
						)
						.withParameter( enhancedField.asDefined().getType().asErasure() )
						.intercept( finalFieldRawWriter( enhancedField ) );
			}

			if ( !compositeOwner
					&& !enhancementContext.isMappedSuperclassClass( managedCtClass )
					&& enhancementContext.isCompositeField( enhancedField )
					&& enhancementContext.doDirtyCheckingInline() ) {
				compositeOwner = true;
			}
		}

		if ( compositeOwner ) {
			builder = builder.implement( constants.INTERFACES_for_CompositeOwner );

			if ( enhancementContext.isCompositeClass( managedCtClass ) ) {
				builder = builder.defineMethod( EnhancerConstants.TRACKER_CHANGER_NAME, void.class, constants.modifierPUBLIC )
						.withParameter( constants.TypeString )
						.intercept( CompositeOwnerNotification.trackChange() );
			}
		}

		if ( enhancementContext.doExtendedEnhancement() ) {
			builder = applyExtended( builder );
		}

		return builder;
	}

	private Implementation fieldReader(AnnotatedFieldDescription enhancedField) {
		if ( enhancementContext.isMappedSuperclassClass( managedCtClass ) ) {
			return FieldAccessor.ofField( enhancedField.getName() ).in( enhancedField.getDeclaringType().asErasure() );
		}
		else if ( !enhancementContext.hasLazyLoadableAttributes( managedCtClass ) || !enhancementContext.isLazyLoadable( enhancedField ) ) {
			if ( enhancedField.getDeclaringType().asErasure().equals( managedCtClass ) ) {
				return FieldAccessor.ofField( enhancedField.getName() ).in( enhancedField.getDeclaringType().asErasure() );
			}
			else {
				return new Implementation.Simple( new FieldMethodReader( managedCtClass, enhancedField ) );
			}
		}
		else {
			return new Implementation.Simple( FieldReaderAppender.of( managedCtClass, enhancedField, constants ) );
		}
	}

	private Implementation fieldWriter(AnnotatedFieldDescription enhancedField) {
		Implementation implementation = fieldWriterImplementation( enhancedField );
		if ( !enhancementContext.isMappedSuperclassClass( managedCtClass ) ) {
			implementation = InlineDirtyCheckingHandler.wrap( managedCtClass, enhancementContext, enhancedField, implementation );
			implementation = BiDirectionalAssociationHandler.wrap( managedCtClass, enhancementContext, enhancedField, implementation );
		}
		return implementation;
	}

	private Implementation fieldWriterImplementation(AnnotatedFieldDescription enhancedField) {
		if ( enhancementContext.isMappedSuperclassClass( managedCtClass ) ) {
			return FieldAccessor.ofField( enhancedField.getName() ).in( enhancedField.getDeclaringType().asErasure() );
		}
		else if ( !enhancementContext.hasLazyLoadableAttributes( managedCtClass ) || !enhancementContext.isLazyLoadable( enhancedField ) ) {
			if ( enhancedField.getDeclaringType().asErasure().equals( managedCtClass ) ) {
				return FieldAccessor.ofField( enhancedField.getName() ).in( enhancedField.getDeclaringType().asErasure() );
			}
			else {
				return new Implementation.Simple( new FieldMethodWriter( managedCtClass, enhancedField ) );
			}
		}
		else {
			return new Implementation.Simple( FieldWriterAppender.of( managedCtClass, enhancedField, constants ) );
		}
	}

	private Implementation finalFieldRawWriter(AnnotatedFieldDescription enhancedField) {
		if ( enhancedField.getDeclaringType().asErasure().equals( managedCtClass ) ) {
			return new Implementation.Simple( new FinalFieldRawWriter( enhancedField ) );
		}
		else {
			return new Implementation.Simple( new FinalFieldMethodRawWriter( managedCtClass, enhancedField ) );
		}
	}

	DynamicType.Builder<?> applyExtended(DynamicType.Builder<?> builder) {
		AsmVisitorWrapper.ForDeclaredMethods.MethodVisitorWrapper enhancer = new FieldAccessEnhancer( managedCtClass, enhancementContext, classPool );
		return builder.visit( new AsmVisitorWrapper.ForDeclaredMethods().invokable( NOT_HIBERNATE_GENERATED, enhancer ) );
	}

	private enum ImmutableAnnotationAppender implements AsmVisitorWrapper.ForDeclaredFields.FieldVisitorWrapper {
		INSTANCE;

		@Override
		public FieldVisitor wrap(
				TypeDescription instrumentedType,
				FieldDescription.InDefinedShape fieldDescription,
				FieldVisitor fieldVisitor) {
			return new FieldVisitor( OpenedClassReader.ASM_API, fieldVisitor ) {
				private boolean immutableAnnotationSeen;

				@Override
				public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
					if ( IMMUTABLE_DESCRIPTOR.equals( descriptor ) ) {
						immutableAnnotationSeen = true;
					}
					return super.visitAnnotation( descriptor, visible );
				}

				@Override
				public void visitEnd() {
					if ( !immutableAnnotationSeen ) {
						final var immutable = super.visitAnnotation( IMMUTABLE_DESCRIPTOR, true );
						if ( immutable != null ) {
							immutable.visitEnd();
						}
					}
					super.visitEnd();
				}
			};
		}
	}

	private static boolean isImmutableBasicType(TypeDefinition type) {
		if ( type.isArray() ) {
			return false;
		}
		else {
			final var erasure = type.asErasure();
			return type.isPrimitive()
				|| type.isEnum()
				|| erasure.isPrimitiveWrapper()
				|| IMMUTABLE_BASIC_TYPES.contains( erasure.getName() )
				|| erasure.getName().startsWith( "java.time." );
		}
	}

	private static class FieldMethodReader implements ByteCodeAppender {

		private final TypeDescription managedCtClass;

		private final AnnotatedFieldDescription persistentField;

		private FieldMethodReader(TypeDescription managedCtClass, AnnotatedFieldDescription persistentField) {
			this.managedCtClass = managedCtClass;
			this.persistentField = persistentField;
		}

		@Override
		public Size apply(
				MethodVisitor methodVisitor,
				Implementation.Context implementationContext,
				MethodDescription instrumentedMethod
		) {
			final String descriptor = persistentField.asDefined().getType().asErasure().getDescriptor();
			methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
			methodVisitor.visitMethodInsn(
					Opcodes.INVOKESPECIAL,
					managedCtClass.getSuperClass().asErasure().getInternalName(),
					readerName( persistentField ),
					Type.getMethodDescriptor( Type.getType( descriptor ) ),
					false
			);
			methodVisitor.visitInsn( Type.getType( descriptor ).getOpcode( Opcodes.IRETURN ) );
			return new Size( persistentField.getType().getStackSize().getSize(),
					instrumentedMethod.getStackSize() );
		}
	}

	private static class FieldMethodWriter implements ByteCodeAppender {

		private final TypeDescription managedCtClass;

		private final AnnotatedFieldDescription persistentField;

		private FieldMethodWriter(TypeDescription managedCtClass, AnnotatedFieldDescription persistentField) {
			this.managedCtClass = managedCtClass;
			this.persistentField = persistentField;
		}

		@Override
		public Size apply(
				MethodVisitor methodVisitor,
				Implementation.Context implementationContext,
				MethodDescription instrumentedMethod
		) {
			final String descriptor = persistentField.asDefined().getType().asErasure().getDescriptor();
			methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
			methodVisitor.visitVarInsn( Type.getType( descriptor ).getOpcode( Opcodes.ILOAD ), 1 );
			methodVisitor.visitMethodInsn(
					Opcodes.INVOKESPECIAL,
					managedCtClass.getSuperClass().asErasure().getInternalName(),
					writerName( persistentField ),
					Type.getMethodDescriptor( Type.getType( void.class ), Type.getType( descriptor ) ),
					false
			);
			methodVisitor.visitInsn( Opcodes.RETURN );
			return new Size( 1 + persistentField.getType().getStackSize().getSize(),
					instrumentedMethod.getStackSize() );
		}
	}

	/**
	 * Generation of a raw final-field write using the PUTFIELD bytecode instruction.
	 * This is used only for lazy-loadable fields: primarily for their initialization after fetching, though the
	 * generated reader may invoke it again on later intercepted reads to overwrite the field with the returned value.
	 * ByteBuddy's {@link FieldAccessor} cannot be used instead, as it explicitly rejects setting a final field.
	 * On the other hand, PUTFIELD works as the "final" modifier is dropped during enhancement transformation.
	 */
	private static class FinalFieldRawWriter implements ByteCodeAppender {

		private final AnnotatedFieldDescription persistentField;

		private FinalFieldRawWriter(AnnotatedFieldDescription persistentField) {
			this.persistentField = persistentField;
		}

		@Override
		public Size apply(
				MethodVisitor methodVisitor,
				Implementation.Context implementationContext,
				MethodDescription instrumentedMethod) {
			final String descriptor = persistentField.asDefined().getType().asErasure().getDescriptor();
			methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
			methodVisitor.visitVarInsn( Type.getType( descriptor ).getOpcode( Opcodes.ILOAD ), 1 );
			methodVisitor.visitFieldInsn(
					Opcodes.PUTFIELD,
					persistentField.getDeclaringType().asErasure().getInternalName(),
					persistentField.getName(),
					descriptor
			);
			methodVisitor.visitInsn( Opcodes.RETURN );
			return new Size( 1 + persistentField.getType().getStackSize().getSize(),
					instrumentedMethod.getStackSize() );
		}
	}

	/**
	 * Generation of a raw final-field write through a call to the raw writer in a superclass, used when the
	 * lazy-loadable field is not directly accessible. It primarily initializes the field after fetching, but may
	 * overwrite it again on later intercepted reads.
	 */
	private static class FinalFieldMethodRawWriter implements ByteCodeAppender {

		private final TypeDescription managedCtClass;

		private final AnnotatedFieldDescription persistentField;

		private FinalFieldMethodRawWriter(
				TypeDescription managedCtClass,
				AnnotatedFieldDescription persistentField) {
			this.managedCtClass = managedCtClass;
			this.persistentField = persistentField;
		}

		@Override
		public Size apply(
				MethodVisitor methodVisitor,
				Implementation.Context implementationContext,
				MethodDescription instrumentedMethod) {
			final String descriptor = persistentField.asDefined().getType().asErasure().getDescriptor();
			methodVisitor.visitVarInsn( Opcodes.ALOAD, 0 );
			methodVisitor.visitVarInsn( Type.getType( descriptor ).getOpcode( Opcodes.ILOAD ), 1 );
			methodVisitor.visitMethodInsn(
					Opcodes.INVOKESPECIAL,
					managedCtClass.getSuperClass().asErasure().getInternalName(),
					PersistentFieldAccessorNames.rawWriterName( persistentField.getDeclaringType().asErasure().getName(), persistentField.getName() ),
					Type.getMethodDescriptor( Type.getType( void.class ), Type.getType( descriptor ) ),
					false
			);
			methodVisitor.visitInsn( Opcodes.RETURN );
			return new Size( 1 + persistentField.getType().getStackSize().getSize(),
					instrumentedMethod.getStackSize() );
		}
	}

	@Override
	public boolean equals(final Object object) {
		if ( this == object ) {
			return true;
		}
		else if ( !(object instanceof PersistentAttributeTransformer that) ) {
			return false;
		}
		else {
			return Objects.equals( managedCtClass, that.managedCtClass );
		}
	}

	@Override
	public int hashCode() {
		return managedCtClass.hashCode();
	}
}

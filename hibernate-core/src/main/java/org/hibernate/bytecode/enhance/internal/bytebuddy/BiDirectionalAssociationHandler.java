package org.hibernate.bytecode.enhance.internal.bytebuddy;

import org.hibernate.bytecode.enhance.spi.PersistentFieldAccessorNames;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

import net.bytebuddy.utility.OpenedClassReader;
import org.hibernate.bytecode.enhance.internal.bytebuddy.EnhancerImpl.AnnotatedFieldDescription;
import org.hibernate.bytecode.enhance.spi.EnhancementException;

import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.annotation.AnnotationValue;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.scaffold.FieldLocator;
import net.bytebuddy.dynamic.scaffold.InstrumentedType;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.implementation.bytecode.ByteCodeAppender;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import net.bytebuddy.jar.asm.Type;

import static org.hibernate.bytecode.enhance.internal.BytecodeEnhancementLogging.ENHANCEMENT_LOGGER;


final class BiDirectionalAssociationHandler implements Implementation {

	static Implementation wrap(
			TypeDescription managedCtClass,
			ByteBuddyEnhancementContext enhancementContext,
			AnnotatedFieldDescription persistentField,
			Implementation implementation) {
		if ( !enhancementContext.doBiDirectionalAssociationManagement() ) {
			return implementation;
		}

		final var targetEntity = getTargetEntityClass( managedCtClass, persistentField );
		if ( targetEntity == null ) {
			return implementation;
		}
		final String mappedBy = getMappedBy( persistentField, targetEntity, enhancementContext );
		final String bidirectionalAttributeName =
				mappedBy == null
						? getMappedByManyToMany( persistentField, targetEntity, enhancementContext )
						: mappedBy;
		if ( bidirectionalAttributeName == null || bidirectionalAttributeName.isEmpty() ) {
			if ( ENHANCEMENT_LOGGER.isInfoEnabled() ) {
				ENHANCEMENT_LOGGER.unableToResolveAssociationTargetField(
						managedCtClass.getName(),
						persistentField.getName(),
						targetEntity.getCanonicalName()
				);
			}
			return implementation;
		}

		final var targetField =
				FieldLocator.ForClassHierarchy.Factory.INSTANCE.make( targetEntity )
						.locate( bidirectionalAttributeName )
						.getField()
						.asDefined();
		final var targetType = targetField.getType().asErasure();
		final String targetFieldDeclarer = targetField.getDeclaringType().getName();

		if ( persistentField.hasAnnotation( OneToOne.class ) ) {
			implementation = Advice.withCustomMapping()
					.bind(
							// We need to make the fieldValue writable for one-to-one to avoid stack overflows
							// when unsetting the inverse field
							new Advice.OffsetMapping.ForField.Resolved.Factory<>(
									CodeTemplates.FieldValue.class,
									persistentField.getFieldDescription(),
									false,
									Assigner.Typing.DYNAMIC
							)
					)
					.bind( CodeTemplates.InverseSide.class, mappedBy != null )
					.to( CodeTemplates.OneToOneHandler.class )
					.wrap( implementation );
		}

		if ( persistentField.hasAnnotation( OneToMany.class ) ) {
			implementation = Advice.withCustomMapping()
					.bind( CodeTemplates.FieldValue.class, persistentField.getFieldDescription() )
					.bind( CodeTemplates.InverseSide.class, mappedBy != null )
					.to( persistentField.getType().asErasure().isAssignableTo( Map.class )
								? CodeTemplates.OneToManyOnMapHandler.class
								: CodeTemplates.OneToManyOnCollectionHandler.class )
					.wrap( implementation );
		}

		if ( persistentField.hasAnnotation( ManyToOne.class ) ) {
			implementation = Advice.withCustomMapping()
					.bind( CodeTemplates.FieldValue.class, persistentField.getFieldDescription() )
					.bind( CodeTemplates.BidirectionalAttribute.class, bidirectionalAttributeName )
					.to( CodeTemplates.ManyToOneHandler.class )
					.wrap( implementation );
		}

		if ( persistentField.hasAnnotation( ManyToMany.class ) ) {

			if ( persistentField.getType().asErasure().isAssignableTo( Map.class )
				|| targetType.isAssignableTo( Map.class ) ) {
				if ( ENHANCEMENT_LOGGER.isInfoEnabled() ) {
					ENHANCEMENT_LOGGER.unsupportedManyToManyMap(
							managedCtClass.getName(),
							persistentField.getName()
					);
				}
				return implementation;
			}

			implementation = Advice.withCustomMapping()
					.bind( CodeTemplates.FieldValue.class, persistentField.getFieldDescription() )
					.bind( CodeTemplates.InverseSide.class, mappedBy != null )
					.bind( CodeTemplates.BidirectionalAttribute.class, bidirectionalAttributeName )
					.to( CodeTemplates.ManyToManyHandler.class )
					.wrap( implementation );
		}

		ENHANCEMENT_LOGGER.mappedByAssociation(
				managedCtClass.getName(),
				persistentField.getName(),
				targetEntity.getName(),
				bidirectionalAttributeName
		);

		return new BiDirectionalAssociationHandler( implementation, managedCtClass, persistentField, targetEntity, targetType, targetFieldDeclarer, bidirectionalAttributeName );
	}

	public static TypeDescription getTargetEntityClass(TypeDescription managedCtClass, AnnotatedFieldDescription persistentField) {
		try {
			final var oto = persistentField.getAnnotation( OneToOne.class );
			final var otm = persistentField.getAnnotation( OneToMany.class );
			final var mto = persistentField.getAnnotation( ManyToOne.class );
			final var mtm = persistentField.getAnnotation( ManyToMany.class );

			final AnnotationValue<?, ?> targetClass;
			if ( oto != null ) {
				targetClass = oto.getValue( new MethodDescription.ForLoadedMethod( OneToOne.class.getDeclaredMethod( "targetEntity" ) ) );
			}
			else if ( otm != null ) {
				targetClass = otm.getValue( new MethodDescription.ForLoadedMethod( OneToMany.class.getDeclaredMethod( "targetEntity" ) ) );
			}
			else if ( mto != null ) {
				targetClass = mto.getValue( new MethodDescription.ForLoadedMethod( ManyToOne.class.getDeclaredMethod( "targetEntity" ) ) );
			}
			else if ( mtm != null ) {
				targetClass = mtm.getValue( new MethodDescription.ForLoadedMethod( ManyToMany.class.getDeclaredMethod( "targetEntity" ) ) );
			}
			else {
				if ( ENHANCEMENT_LOGGER.isInfoEnabled() ) {
					ENHANCEMENT_LOGGER.unableToResolveAssociationTargetType(
							managedCtClass.getName(),
							persistentField.getName()
					);
				}
				return null;
			}
			if ( !targetClass.resolve( TypeDescription.class ).represents( void.class ) ) {
				return targetClass.resolve( TypeDescription.class );
			}
		}
		catch (NoSuchMethodException ignored) {
		}

		return entityType( target( persistentField ) );
	}

	private static TypeDescription.Generic target(AnnotatedFieldDescription persistentField) {
		final var access =
				persistentField.getDeclaringType().asErasure()
						.getDeclaredAnnotations().ofType( Access.class );
		if ( access != null && access.load().value() == AccessType.FIELD ) {
			return persistentField.getType();
		}
		else {
			final var getter = persistentField.getGetter();
			return getter.isPresent() ? getter.get().getReturnType() : persistentField.getType();
		}
	}

	private static String getMappedBy(
			AnnotatedFieldDescription target,
			TypeDescription targetEntity,
			ByteBuddyEnhancementContext context) {
		final String mappedBy = getMappedByFromAnnotation( target );
		if ( mappedBy == null || mappedBy.isEmpty() ) {
			return null;
		}
		else {
			// HHH-13446 - mappedBy from annotation may not be a valid bidirectional association, verify by calling isValidMappedBy()
			return isValidMappedBy( target, targetEntity, mappedBy, context ) ? mappedBy : null;
		}
	}

	private static boolean isValidMappedBy(
			AnnotatedFieldDescription persistentField,
			TypeDescription targetEntity,
			String mappedBy,
			ByteBuddyEnhancementContext context) {
		try {
			final var fieldDescription =
					FieldLocator.ForClassHierarchy.Factory.INSTANCE.make( targetEntity )
							.locate( mappedBy ).getField();
			final var annotatedField = new AnnotatedFieldDescription( context, fieldDescription );
			return context.isPersistentField( annotatedField )
				&& persistentField.getDeclaringType().asErasure()
						.isAssignableTo( entityType( fieldDescription.getType() ) );
		}
		catch ( IllegalStateException e ) {
			return false;
		}
	}
	private static String getMappedByFromAnnotation(AnnotatedFieldDescription target) {
		try {
			final var oto = target.getAnnotation( OneToOne.class );
			if ( oto != null ) {
				return oto.getValue( new MethodDescription.ForLoadedMethod( OneToOne.class.getDeclaredMethod( "mappedBy" ) ) )
						.resolve( String.class );
			}
			final var otm = target.getAnnotation( OneToMany.class );
			if ( otm != null ) {
				return otm.getValue( new MethodDescription.ForLoadedMethod( OneToMany.class.getDeclaredMethod( "mappedBy" ) ) )
						.resolve( String.class );
			}
			final var mtm = target.getAnnotation( ManyToMany.class );
			if ( mtm != null ) {
				return mtm.getValue( new MethodDescription.ForLoadedMethod( ManyToMany.class.getDeclaredMethod( "mappedBy" ) ) )
						.resolve( String.class );
			}
		}
		catch (NoSuchMethodException ignored) {
		}
		return null;
	}

	private static String getMappedByManyToMany(AnnotatedFieldDescription target, TypeDescription targetEntity, ByteBuddyEnhancementContext context) {
		for ( final var fieldDescription : targetEntity.getDeclaredFields() ) {
			final var annotatedField = new AnnotatedFieldDescription( context, fieldDescription );
			if ( context.isPersistentField( annotatedField )
					&& target.getName().equals( getMappedBy( annotatedField, entityType( annotatedField.getType() ), context ) )
					&& target.getDeclaringType().asErasure().isAssignableTo( entityType( annotatedField.getType() ) ) ) {
				if ( ENHANCEMENT_LOGGER.isTraceEnabled() ) {
					ENHANCEMENT_LOGGER.tracef(
							"mappedBy association for field [%s#%s] is [%s#%s]",
							target.getDeclaringType().asErasure().getName(),
							target.getName(),
							targetEntity.getName(),
							fieldDescription.getName()
					);
				}
				return fieldDescription.getName();
			}
		}
		return null;
	}

	private static TypeDescription entityType(TypeDescription.Generic type) {
		final var erasure = type.asErasure();
		if ( type.getSort().isParameterized() ) {
			if ( erasure.isAssignableTo( Collection.class ) ) {
				return type.getTypeArguments().get( 0 ).asErasure();
			}
			if ( erasure.isAssignableTo( Map.class ) ) {
				return type.getTypeArguments().get( 1 ).asErasure();
			}
		}
		return erasure;
	}

	private final Implementation delegate;

	private final TypeDescription entity;
	private final AnnotatedFieldDescription field;

	private final TypeDescription targetEntity;

	private final TypeDescription targetType;

	private final String targetFieldDeclarer;

	private final String bidirectionalAttributeName;

	private BiDirectionalAssociationHandler(
			Implementation delegate,
			TypeDescription entity,
			AnnotatedFieldDescription field,
			TypeDescription targetEntity,
			TypeDescription targetType,
			String targetFieldDeclarer,
			String bidirectionalAttributeName) {
		this.delegate = delegate;
		this.entity = entity;
		this.field = field;
		this.targetEntity = targetEntity;
		this.targetType = targetType;
		this.targetFieldDeclarer = targetFieldDeclarer;
		this.bidirectionalAttributeName = bidirectionalAttributeName;
	}

	@Override
	public ByteCodeAppender appender(Target implementationTarget) {
		return new WrappingAppender( delegate.appender( implementationTarget ) );
	}

	@Override
	public InstrumentedType prepare(InstrumentedType instrumentedType) {
		return delegate.prepare( instrumentedType );
	}

	private class WrappingAppender implements ByteCodeAppender {

		private final ByteCodeAppender delegate;

		private WrappingAppender(ByteCodeAppender delegate) {
			this.delegate = delegate;
		}

		@Override
		public Size apply(
				MethodVisitor methodVisitor, Context implementationContext, MethodDescription instrumentedMethod) {
			return delegate.apply( new MethodVisitor( OpenedClassReader.ASM_API, methodVisitor ) {
				@Override
				public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean itf) {
					if ( owner.startsWith( Type.getInternalName( CodeTemplates.class ) ) ) {
						final String targetEntityInternalName = targetEntity.getInternalName();
						switch ( name ) {
							case "getter" -> {
								super.visitTypeInsn( Opcodes.CHECKCAST, targetEntityInternalName );
								super.visitMethodInsn(
										Opcodes.INVOKEVIRTUAL,
										targetEntityInternalName,
										PersistentFieldAccessorNames.readerName(
												targetFieldDeclarer,
												bidirectionalAttributeName
										),
										Type.getMethodDescriptor( Type.getType( targetType.getDescriptor() ) ),
										false
								);
							}
							case "getterSelf" -> {
								super.visitVarInsn( Opcodes.ALOAD, 0 );
								super.visitMethodInsn(
										Opcodes.INVOKEVIRTUAL,
										entity.getInternalName(),
										PersistentFieldAccessorNames.readerName(
												field.getDeclaringType().asErasure().getName(),
												field.getName()
										),
										Type.getMethodDescriptor( Type.getType( field.asDefined().getDescriptor() ) ),
										false
								);
							}
							case "setterSelf" -> {
								super.visitInsn( Opcodes.POP );
								super.visitTypeInsn( Opcodes.CHECKCAST, targetEntityInternalName );
								super.visitVarInsn( Opcodes.ALOAD, 0 );
								super.visitMethodInsn(
										Opcodes.INVOKEVIRTUAL,
										targetEntityInternalName,
										PersistentFieldAccessorNames.writerName(
												targetFieldDeclarer,
												bidirectionalAttributeName
										),
										Type.getMethodDescriptor( Type.getType( void.class ),
												Type.getType( targetType.getDescriptor() ) ),
										false
								);
							}
							case "setterNull" -> {
								super.visitInsn( Opcodes.POP );
								super.visitTypeInsn( Opcodes.CHECKCAST, targetEntityInternalName );
								super.visitInsn( Opcodes.ACONST_NULL );
								super.visitMethodInsn(
										Opcodes.INVOKEVIRTUAL,
										targetEntityInternalName,
										PersistentFieldAccessorNames.writerName(
												targetFieldDeclarer,
												bidirectionalAttributeName
										),
										Type.getMethodDescriptor( Type.getType( void.class ),
												Type.getType( targetType.getDescriptor() ) ),
										false
								);
							}
							default -> throw new EnhancementException( "Unknown template method: " + name );
						}
					}
					else {
						super.visitMethodInsn( opcode, owner, name, desc, itf );
					}
				}
			}, implementationContext, instrumentedMethod );
		}
	}

	@Override
	public boolean equals(final Object object) {
		if (this == object) {
			return true;
		}
		else if ( !(object instanceof BiDirectionalAssociationHandler that ) ) {
			return false;
		}
		else {
			return Objects.equals( this.delegate, that.delegate )
				&& Objects.equals( this.targetEntity, that.targetEntity )
				&& Objects.equals( this.targetType, that.targetType )
				&& Objects.equals( this.bidirectionalAttributeName, that.bidirectionalAttributeName );
		}
	}

	@Override
	public int hashCode() {
		return Objects.hash( delegate, targetEntity, targetType, bidirectionalAttributeName );
	}
}

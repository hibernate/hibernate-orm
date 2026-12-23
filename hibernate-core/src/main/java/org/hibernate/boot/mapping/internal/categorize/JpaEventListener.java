package org.hibernate.boot.mapping.internal.categorize;

import org.hibernate.boot.jaxb.mapping.spi.JaxbEntityListenerImpl;
import org.hibernate.boot.jaxb.mapping.spi.JaxbLifecycleCallback;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.jaxb.mapping.spi.JaxbPersistenceUnitDefaultsImpl;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.jpa.event.spi.CallbackType;
import org.hibernate.models.ModelsException;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MethodDetails;
import org.hibernate.models.spi.AnnotationDescriptor;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.MutableMemberDetails;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.PostDelete;
import jakarta.persistence.PostInsert;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;
import jakarta.persistence.PostUpsert;
import jakarta.persistence.PreDelete;
import jakarta.persistence.PreInsert;
import jakarta.persistence.PreMerge;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.PreUpsert;

/// Categorized JPA lifecycle callback descriptor.
///
/// A listener may represent callback methods declared directly on a managed type or
/// listener methods declared on a separate listener class.  XML mappings identify
/// callback methods by name, while annotations identify them by lifecycle callback
/// annotations.
///
/// @see JaxbPersistenceUnitDefaultsImpl#getEntityListenerContainer()
/// @see JaxbEntityListenerImpl
/// @see GlobalRegistrations#getEntityListenerRegistrations()
///
/// @since 9.0
/// @author Steve Ebersole
public class JpaEventListener {

	private final JpaEventListenerStyle consumerType;
	private final ClassDetails listenerClass;

	private final MethodDetails prePersistMethod;
	private final MethodDetails postPersistMethod;

	private final MethodDetails preInsertMethod;
	private final MethodDetails postInsertMethod;

	private final MethodDetails preRemoveMethod;
	private final MethodDetails postRemoveMethod;

	private final MethodDetails preDeleteMethod;
	private final MethodDetails postDeleteMethod;

	private final MethodDetails preMergeMethod;

	private final MethodDetails preUpdateMethod;
	private final MethodDetails postUpdateMethod;

	private final MethodDetails preUpsertMethod;
	private final MethodDetails postUpsertMethod;

	private final MethodDetails postLoadMethod;

	/// Create a lifecycle callback descriptor from already-resolved callback methods.
	public JpaEventListener(
			JpaEventListenerStyle consumerType,
			ClassDetails listenerClass,
			MethodDetails prePersistMethod,
			MethodDetails postPersistMethod,
			MethodDetails preInsertMethod,
			MethodDetails postInsertMethod,
			MethodDetails preRemoveMethod,
			MethodDetails postRemoveMethod,
			MethodDetails preDeleteMethod,
			MethodDetails postDeleteMethod,
			MethodDetails preMergeMethod,
			MethodDetails preUpdateMethod,
			MethodDetails postUpdateMethod,
			MethodDetails preUpsertMethod,
			MethodDetails postUpsertMethod,
			MethodDetails postLoadMethod) {
		this.consumerType = consumerType;
		this.listenerClass = listenerClass;
		this.prePersistMethod = prePersistMethod;
		this.postPersistMethod = postPersistMethod;
		this.preInsertMethod = preInsertMethod;
		this.postInsertMethod = postInsertMethod;
		this.preRemoveMethod = preRemoveMethod;
		this.postRemoveMethod = postRemoveMethod;
		this.preDeleteMethod = preDeleteMethod;
		this.postDeleteMethod = postDeleteMethod;
		this.preMergeMethod = preMergeMethod;
		this.preUpdateMethod = preUpdateMethod;
		this.postUpdateMethod = postUpdateMethod;
		this.preUpsertMethod = preUpsertMethod;
		this.postUpsertMethod = postUpsertMethod;
		this.postLoadMethod = postLoadMethod;
	}

	/// The style that determines the expected callback method signature.
	public JpaEventListenerStyle getStyle() {
		return consumerType;
	}

	/// The managed type or listener class declaring the callback methods.
	public ClassDetails getCallbackClass() {
		return listenerClass;
	}

	/// Callback method for {@link PrePersist}, or {@code null} when none is declared.
	public MethodDetails getPrePersistMethod() {
		return prePersistMethod;
	}

	/// Callback method for {@link PostPersist}, or {@code null} when none is declared.
	public MethodDetails getPostPersistMethod() {
		return postPersistMethod;
	}

	/// Callback method for {@link PreInsert}, or {@code null} when none is declared.
	public MethodDetails getPreInsertMethod() {
		return preInsertMethod;
	}

	/// Callback method for {@link PostInsert}, or {@code null} when none is declared.
	public MethodDetails getPostInsertMethod() {
		return postInsertMethod;
	}

	/// Callback method for {@link PreRemove}, or {@code null} when none is declared.
	public MethodDetails getPreRemoveMethod() {
		return preRemoveMethod;
	}

	/// Callback method for {@link PostRemove}, or {@code null} when none is declared.
	public MethodDetails getPostRemoveMethod() {
		return postRemoveMethod;
	}

	/// Callback method for {@link PreDelete}, or {@code null} when none is declared.
	public MethodDetails getPreDeleteMethod() {
		return preDeleteMethod;
	}

	/// Callback method for {@link PostDelete}, or {@code null} when none is declared.
	public MethodDetails getPostDeleteMethod() {
		return postDeleteMethod;
	}

	/// Callback method for {@link PreMerge}, or {@code null} when none is declared.
	public MethodDetails getPreMergeMethod() {
		return preMergeMethod;
	}

	/// Callback method for {@link PreUpdate}, or {@code null} when none is declared.
	public MethodDetails getPreUpdateMethod() {
		return preUpdateMethod;
	}

	/// Callback method for {@link PostUpdate}, or {@code null} when none is declared.
	public MethodDetails getPostUpdateMethod() {
		return postUpdateMethod;
	}

	/// Callback method for {@link PreUpsert}, or {@code null} when none is declared.
	public MethodDetails getPreUpsertMethod() {
		return preUpsertMethod;
	}

	/// Callback method for {@link PostUpsert}, or {@code null} when none is declared.
	public MethodDetails getPostUpsertMethod() {
		return postUpsertMethod;
	}

	/// Callback method for {@link PostLoad}, or {@code null} when none is declared.
	public MethodDetails getPostLoadMethod() {
		return postLoadMethod;
	}

	public boolean hasCallbackMethods() {
		return prePersistMethod != null
				|| postPersistMethod != null
				|| preInsertMethod != null
				|| postInsertMethod != null
				|| preRemoveMethod != null
				|| postRemoveMethod != null
				|| preDeleteMethod != null
				|| postDeleteMethod != null
				|| preMergeMethod != null
				|| preUpdateMethod != null
				|| postUpdateMethod != null
				|| preUpsertMethod != null
				|| postUpsertMethod != null
				|| postLoadMethod != null;
	}

	public JpaEventListener withoutCallbacksOverriddenBy(JpaEventListener localCallback) {
		if ( consumerType != JpaEventListenerStyle.CALLBACK
				|| localCallback == null
				|| localCallback.consumerType != JpaEventListenerStyle.CALLBACK ) {
			return this;
		}
		return new JpaEventListener(
				consumerType,
				listenerClass,
				overrides( prePersistMethod, localCallback.prePersistMethod ) ? null : prePersistMethod,
				overrides( postPersistMethod, localCallback.postPersistMethod ) ? null : postPersistMethod,
				overrides( preInsertMethod, localCallback.preInsertMethod ) ? null : preInsertMethod,
				overrides( postInsertMethod, localCallback.postInsertMethod ) ? null : postInsertMethod,
				overrides( preRemoveMethod, localCallback.preRemoveMethod ) ? null : preRemoveMethod,
				overrides( postRemoveMethod, localCallback.postRemoveMethod ) ? null : postRemoveMethod,
				overrides( preDeleteMethod, localCallback.preDeleteMethod ) ? null : preDeleteMethod,
				overrides( postDeleteMethod, localCallback.postDeleteMethod ) ? null : postDeleteMethod,
				overrides( preMergeMethod, localCallback.preMergeMethod ) ? null : preMergeMethod,
				overrides( preUpdateMethod, localCallback.preUpdateMethod ) ? null : preUpdateMethod,
				overrides( postUpdateMethod, localCallback.postUpdateMethod ) ? null : postUpdateMethod,
				overrides( preUpsertMethod, localCallback.preUpsertMethod ) ? null : preUpsertMethod,
				overrides( postUpsertMethod, localCallback.postUpsertMethod ) ? null : postUpsertMethod,
				overrides( postLoadMethod, localCallback.postLoadMethod ) ? null : postLoadMethod
		);
	}

	private static boolean overrides(MethodDetails inheritedMethod, MethodDetails localMethod) {
		return inheritedMethod != null
				&& localMethod != null
				&& inheritedMethod.getName().equals( localMethod.getName() )
				&& inheritedMethod.getArgumentTypes().equals( localMethod.getArgumentTypes() );
	}

	/**
	 * Create a listener descriptor from XML (with explicitly named methods)
	 *
	 * @see JaxbPersistenceUnitDefaultsImpl#getEntityListenerContainer()
	 * @see JaxbEntityListenerImpl
	 * @see GlobalRegistrations#getEntityListenerRegistrations()
	 */
	public static List<JpaEventListener> from(
			JpaEventListenerStyle consumerType,
			ClassDetails listenerClassDetails,
			JaxbEntityListenerImpl jaxbMapping,
			ModelsContext modelsContext) {
		return from( consumerType, listenerClassDetails, jaxbMapping, modelsContext, true );
	}

	/// Create handlers from XML representation of a [callback][JpaEventListenerStyle#CALLBACK]
	/// or [listener][JpaEventListenerStyle#LISTENER].
	///
	/// Each callback element may match several overloads of the named method; every overload
	/// with a valid signature is registered, as a separate handler, provided no two methods
	/// handle the same event for the same parameter type.
	public static List<JpaEventListener> from(
			JpaEventListenerStyle consumerType,
			ClassDetails listenerClassDetails,
			JaxbEntityListenerImpl jaxbMapping,
			ModelsContext modelsContext,
			boolean errorIfEmpty) {
		if ( isImplicitMethodMappings( jaxbMapping ) ) {
			if ( consumerType == JpaEventListenerStyle.LISTENER ) {
				// a listener class may have several callback methods for the same event,
				// provided they accept different parameter types
				return listenersForTarget( listenerClassDetails, null, errorIfEmpty );
			}
			final var handler = from( consumerType, listenerClassDetails, !errorIfEmpty );
			return handler.hasCallbackMethods() ? List.of( handler ) : List.of();
		}

		final List<JpaEventListener> lifecycleEventHandlers = new ArrayList<>();
		applyXmlCallbacks( jaxbMapping.getPrePersist(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_PERSIST, CallbackType.PRE_PERSIST, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostPersist(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_PERSIST, CallbackType.POST_PERSIST, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreRemove(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_REMOVE, CallbackType.PRE_REMOVE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostRemove(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_REMOVE, CallbackType.POST_REMOVE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreUpdate(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_UPDATE, CallbackType.PRE_UPDATE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostUpdate(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_UPDATE, CallbackType.POST_UPDATE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostLoad(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_LOAD, CallbackType.POST_LOAD, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreMerge(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_MERGE, CallbackType.PRE_MERGE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreInsert(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_INSERT, CallbackType.PRE_INSERT, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostInsert(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_INSERT, CallbackType.POST_INSERT, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreUpsert(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_UPSERT, CallbackType.PRE_UPSERT, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostUpsert(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_UPSERT, CallbackType.POST_UPSERT, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPreDelete(), consumerType, listenerClassDetails,
				JpaAnnotations.PRE_DELETE, CallbackType.PRE_DELETE, modelsContext, lifecycleEventHandlers );
		applyXmlCallbacks( jaxbMapping.getPostDelete(), consumerType, listenerClassDetails,
				JpaAnnotations.POST_DELETE, CallbackType.POST_DELETE, modelsContext, lifecycleEventHandlers );

		if ( errorIfEmpty && lifecycleEventHandlers.isEmpty() ) {
			throw new ModelsException( "Mapping for entity listener '"
										+ listenerClassDetails.getClassName()
										+ "' specified no callback methods" );
		}
		return lifecycleEventHandlers;
	}

	public static boolean hasExplicitXmlCallbackMappings(JaxbEntityListenerImpl jaxbMapping) {
		return !isImplicitMethodMappings( jaxbMapping );
	}

	// Registers the methods referenced by the XML callback elements mapped to a single
	// lifecycle event (e.g. all the `<pre-persist>` elements of an `<entity-listener>`).
	//
	// For each element, every method of the listener class named by its `method-name` and
	// having a valid callback signature for the given `consumerType` is:
	//
	// - registered as a separate JpaEventListener for `callbackType`, and
	// - annotated with the corresponding callback annotation, so that the XML mapping is
	//   reflected in the models.
	//
	// A method already registered for `callbackType` (e.g. because several elements name the
	// same method) is skipped. Registering two different methods for the same event and the
	// same parameter type fails, see addIfAbsent.
	private static <A extends Annotation> void applyXmlCallbacks(
			List<? extends JaxbLifecycleCallback> lifecycleCallbacks,
			JpaEventListenerStyle consumerType,
			ClassDetails listenerClassDetails,
			AnnotationDescriptor<A> annotationDescriptor,
			CallbackType callbackType,
			ModelsContext modelsContext,
			List<JpaEventListener> lifecycleEventHandlers) {
		for ( var lifecycleCallback : lifecycleCallbacks ) {
			final String methodName = lifecycleCallback.getMethodName();
			listenerClassDetails.forEachMethod( (index, methodDetails) -> {
				if ( methodDetails.getName().equals( methodName )
						&& matchesSignature( consumerType, methodDetails )
						&& !isRegistered( callbackType, methodDetails, lifecycleEventHandlers ) ) {
					addListenerMethodIfAbsent( listenerClassDetails, callbackType, methodDetails, lifecycleEventHandlers );
					( (MutableMemberDetails) methodDetails )
							.applyAnnotationUsage( annotationDescriptor, modelsContext );
				}
			} );
		}
	}

	// Whether the given method is already registered as the `callbackType` callback
	// of one of the given handlers.
	private static boolean isRegistered(
			CallbackType callbackType,
			MethodDetails methodDetails,
			List<JpaEventListener> lifecycleEventHandlers) {
		for ( var existing : lifecycleEventHandlers ) {
			if ( existing.getCallbackMethod( callbackType ) == methodDetails ) {
				return true;
			}
		}
		return false;
	}

	private static boolean isImplicitMethodMappings(JaxbEntityListenerImpl jaxbMapping) {
		return jaxbMapping.getPrePersist().isEmpty()
			&& jaxbMapping.getPreUpdate().isEmpty()
			&& jaxbMapping.getPreRemove().isEmpty()
			&& jaxbMapping.getPostLoad().isEmpty()
			&& jaxbMapping.getPostPersist().isEmpty()
			&& jaxbMapping.getPostUpdate().isEmpty()
			&& jaxbMapping.getPostRemove().isEmpty()
			&& jaxbMapping.getPreMerge().isEmpty()
			&& jaxbMapping.getPreInsert().isEmpty()
			&& jaxbMapping.getPostInsert().isEmpty()
			&& jaxbMapping.getPreUpsert().isEmpty()
			&& jaxbMapping.getPostUpsert().isEmpty()
			&& jaxbMapping.getPreDelete().isEmpty()
			&& jaxbMapping.getPostDelete().isEmpty();
	}

	private static void errorIfEmpty(JpaEventListener jpaEventListener) {
		if ( jpaEventListener.prePersistMethod == null
				&& jpaEventListener.postPersistMethod == null
				&& jpaEventListener.preInsertMethod == null
				&& jpaEventListener.postInsertMethod == null
				&& jpaEventListener.preRemoveMethod == null
				&& jpaEventListener.postRemoveMethod == null
				&& jpaEventListener.preDeleteMethod == null
				&& jpaEventListener.postDeleteMethod == null
				&& jpaEventListener.preMergeMethod == null
				&& jpaEventListener.preUpdateMethod == null
				&& jpaEventListener.postUpdateMethod == null
				&& jpaEventListener.preUpsertMethod == null
				&& jpaEventListener.postUpsertMethod == null
				&& jpaEventListener.postLoadMethod == null ) {
			throw new ModelsException( "Mapping for entity-listener specified no callback methods - " + jpaEventListener.listenerClass.getClassName() );
		}
	}

	/// Create a listener descriptor from annotation-declared callback methods.
	public static JpaEventListener from(JpaEventListenerStyle consumerType, ClassDetails listenerClassDetails) {
		return from( consumerType, listenerClassDetails, false );
	}

	private static JpaEventListener from(
			JpaEventListenerStyle consumerType,
			ClassDetails listenerClassDetails,
			boolean allowEmpty) {
		final MutableObject<MethodDetails> prePersistMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postPersistMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preInsertMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postInsertMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preRemoveMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postRemoveMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preDeleteMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postDeleteMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preMergeMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preUpdateMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postUpdateMethod = new MutableObject<>();
		final MutableObject<MethodDetails> preUpsertMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postUpsertMethod = new MutableObject<>();
		final MutableObject<MethodDetails> postLoadMethod = new MutableObject<>();

		listenerClassDetails.getMethods().forEach( methodDetails -> {
			if ( methodDetails.hasDirectAnnotationUsage( PrePersist.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				prePersistMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostPersist.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postPersistMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreInsert.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preInsertMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostInsert.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postInsertMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreRemove.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preRemoveMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostRemove.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postRemoveMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreDelete.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preDeleteMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostDelete.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postDeleteMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreMerge.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preMergeMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreUpdate.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preUpdateMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostUpdate.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postUpdateMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PreUpsert.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				preUpsertMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostUpsert.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postUpsertMethod.set( methodDetails );
			}
			else if ( methodDetails.hasDirectAnnotationUsage( PostLoad.class )
					&& matchesSignature( consumerType, methodDetails ) ) {
				postLoadMethod.set( methodDetails );
			}
		} );

		final JpaEventListener jpaEventListener = new JpaEventListener(
				consumerType,
				listenerClassDetails,
				prePersistMethod.get(),
				postPersistMethod.get(),
				preInsertMethod.get(),
				postInsertMethod.get(),
				preRemoveMethod.get(),
				postRemoveMethod.get(),
				preDeleteMethod.get(),
				postDeleteMethod.get(),
				preMergeMethod.get(),
				preUpdateMethod.get(),
				postUpdateMethod.get(),
				preUpsertMethod.get(),
				postUpsertMethod.get(),
				postLoadMethod.get()
		);
		if ( !allowEmpty ) {
			errorIfEmpty( jpaEventListener );
		}
		return jpaEventListener;
	}

	public static List<JpaEventListener> listenerMethods(ClassDetails listenerClassDetails) {
		final List<JpaEventListener> descriptors = listenerMethodsOrEmpty( listenerClassDetails );
		if ( descriptors.isEmpty() ) {
			throw new ModelsException( "Mapping for entity-listener specified no callback methods - "
					+ listenerClassDetails.getClassName() );
		}
		return descriptors;
	}

	static List<JpaEventListener> listenerMethodsOrEmpty(ClassDetails listenerClassDetails) {
		final List<JpaEventListener> descriptors = new ArrayList<>();
		collectListenerMethods( listenerClassDetails, null, descriptors );
		return descriptors;
	}

	public static List<JpaEventListener> listenersForTarget(
			ClassDetails listenerClassDetails,
			ClassDetails targetClassDetails) {
		return listenersForTarget( listenerClassDetails, targetClassDetails, true );
	}

	private static List<JpaEventListener> listenersForTarget(
			ClassDetails listenerClassDetails,
			ClassDetails targetClassDetails,
			boolean errorIfEmpty
	) {
		final List<JpaEventListener> descriptors = new ArrayList<>();
		collectListenerMethods( listenerClassDetails, targetClassDetails, descriptors );
		if ( errorIfEmpty && descriptors.isEmpty() ) {
			throw new ModelsException( "Mapping for entity-listener specified no callback methods matching target "
					+ ( targetClassDetails == null ? "<any>" : targetClassDetails.getClassName() )
					+ " - " + listenerClassDetails.getClassName() );
		}
		return descriptors;
	}

	private static void collectListenerMethods(
			ClassDetails listenerClassDetails,
			ClassDetails targetClassDetails,
			List<JpaEventListener> descriptors) {
		listenerClassDetails.getMethods().forEach( methodDetails -> {
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PrePersist.class, CallbackType.PRE_PERSIST, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostPersist.class, CallbackType.POST_PERSIST, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreInsert.class, CallbackType.PRE_INSERT, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostInsert.class, CallbackType.POST_INSERT, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreRemove.class, CallbackType.PRE_REMOVE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostRemove.class, CallbackType.POST_REMOVE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreDelete.class, CallbackType.PRE_DELETE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostDelete.class, CallbackType.POST_DELETE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreMerge.class, CallbackType.PRE_MERGE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreUpdate.class, CallbackType.PRE_UPDATE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostUpdate.class, CallbackType.POST_UPDATE, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PreUpsert.class, CallbackType.PRE_UPSERT, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostUpsert.class, CallbackType.POST_UPSERT, descriptors );
			collectListenerMethod( listenerClassDetails, targetClassDetails, methodDetails, PostLoad.class, CallbackType.POST_LOAD, descriptors );
		} );
	}

	private static void collectListenerMethod(
			ClassDetails listenerClassDetails,
			ClassDetails targetClassDetails,
			MethodDetails methodDetails,
			Class<? extends java.lang.annotation.Annotation> callbackAnnotation,
			CallbackType callbackType,
			List<JpaEventListener> descriptors) {
		if ( !methodDetails.hasDirectAnnotationUsage( callbackAnnotation ) ) {
			return;
		}
		if ( !matchesSignature( JpaEventListenerStyle.LISTENER, methodDetails ) ) {
			throw new ModelsException( "Callback methods annotated for "
					+ callbackAnnotation.getName() + " in "
					+ listenerClassDetails.getClassName()
					+ " must have signature void <METHOD>(<ENTITY>)"
					+ ": " + methodDetails );
		}
		if ( targetClassDetails != null
				&& !methodDetails.getArgumentTypes().get( 0 ).toJavaClass()
						.isAssignableFrom( targetClassDetails.toJavaClass() ) ) {
			return;
		}
		addListenerMethodIfAbsent( listenerClassDetails, callbackType, methodDetails, descriptors );
	}

	private static void addListenerMethodIfAbsent(
			ClassDetails listenerClassDetails,
			CallbackType callbackType,
			MethodDetails methodDetails,
			List<JpaEventListener> descriptors) {
		for ( JpaEventListener existing : descriptors ) {
			final MethodDetails existingMethod = existing.getCallbackMethod( callbackType );
			if ( existingMethod != null && hasSameParameterType( existingMethod, methodDetails ) ) {
				if ( existingMethod != methodDetails ) {
					throw new ModelsException(
							"You can only annotate one callback method per callback type and parameter type"
									+ " for " + callbackType.getCallbackAnnotation().getSimpleName()
									+ " in callback class: " + listenerClassDetails.getClassName() );
				}
				return;
			}
		}
		descriptors.add( withCallbackMethod( listenerClassDetails, callbackType, methodDetails ) );
	}

	private static boolean hasSameParameterType(MethodDetails first, MethodDetails second) {
		return first.getArgumentTypes().get( 0 ).toJavaClass()
				.equals( second.getArgumentTypes().get( 0 ).toJavaClass() );
	}

	private MethodDetails getCallbackMethod(CallbackType callbackType) {
		return switch ( callbackType ) {
			case PRE_PERSIST -> prePersistMethod;
			case POST_PERSIST -> postPersistMethod;
			case PRE_INSERT -> preInsertMethod;
			case POST_INSERT -> postInsertMethod;
			case PRE_REMOVE -> preRemoveMethod;
			case POST_REMOVE -> postRemoveMethod;
			case PRE_DELETE -> preDeleteMethod;
			case POST_DELETE -> postDeleteMethod;
			case PRE_MERGE -> preMergeMethod;
			case PRE_UPDATE -> preUpdateMethod;
			case POST_UPDATE -> postUpdateMethod;
			case PRE_UPSERT -> preUpsertMethod;
			case POST_UPSERT -> postUpsertMethod;
			case POST_LOAD -> postLoadMethod;
		};
	}

	private static JpaEventListener withCallbackMethod(
			ClassDetails listenerClassDetails,
			CallbackType callbackType,
			MethodDetails methodDetails) {
		return new JpaEventListener(
				JpaEventListenerStyle.LISTENER,
				listenerClassDetails,
				callbackType == CallbackType.PRE_PERSIST ? methodDetails : null,
				callbackType == CallbackType.POST_PERSIST ? methodDetails : null,
				callbackType == CallbackType.PRE_INSERT ? methodDetails : null,
				callbackType == CallbackType.POST_INSERT ? methodDetails : null,
				callbackType == CallbackType.PRE_REMOVE ? methodDetails : null,
				callbackType == CallbackType.POST_REMOVE ? methodDetails : null,
				callbackType == CallbackType.PRE_DELETE ? methodDetails : null,
				callbackType == CallbackType.POST_DELETE ? methodDetails : null,
				callbackType == CallbackType.PRE_MERGE ? methodDetails : null,
				callbackType == CallbackType.PRE_UPDATE ? methodDetails : null,
				callbackType == CallbackType.POST_UPDATE ? methodDetails : null,
				callbackType == CallbackType.PRE_UPSERT ? methodDetails : null,
				callbackType == CallbackType.POST_UPSERT ? methodDetails : null,
				callbackType == CallbackType.POST_LOAD ? methodDetails : null
		);
	}

	/// Try to interpret the class as an entity callback class.
	///
	/// @return the callback descriptor, or {@code null} when no callback methods are declared
	public static JpaEventListener tryAsCallback(ClassDetails classDetails) {
		try {
			return from( JpaEventListenerStyle.CALLBACK, classDetails );
		}
		catch ( ModelsException e ) {
			return null;
		}
	}

	/// Whether the method has the legal signature for the given callback style.
	public static boolean matchesSignature(JpaEventListenerStyle callbackType, MethodDetails methodDetails) {
		if ( callbackType == JpaEventListenerStyle.CALLBACK ) {
			// should have no arguments.  and technically (spec) have a void return
			return methodDetails.getArgumentTypes().isEmpty()
					&& methodDetails.getReturnType() == ClassDetails.VOID_CLASS_DETAILS;
		}
		else {
			assert callbackType == JpaEventListenerStyle.LISTENER;
			// should have 1 argument.  and technically (spec) have a void return
			return methodDetails.getArgumentTypes().size() == 1
					&& methodDetails.getReturnType() == ClassDetails.VOID_CLASS_DETAILS;
		}
	}

}

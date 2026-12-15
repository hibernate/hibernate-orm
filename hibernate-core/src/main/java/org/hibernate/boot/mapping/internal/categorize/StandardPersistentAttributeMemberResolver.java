package org.hibernate.boot.mapping.internal.categorize;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.hibernate.MappingException;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.FieldDetails;
import org.hibernate.models.spi.MemberDetails;
import org.hibernate.models.spi.MethodDetails;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;

/// Standard implementation of the PersistentAttributeMemberResolver contract
/// based strictly on the JPA specification.
///
/// @since 9.0
/// @author Steve Ebersole
public class StandardPersistentAttributeMemberResolver extends AbstractPersistentAttributeMemberResolver {
	/// Singleton access
	public static final StandardPersistentAttributeMemberResolver INSTANCE = new StandardPersistentAttributeMemberResolver();

	@Override
	protected List<MemberDetails> resolveAttributesMembers(
			Function<FieldDetails,Boolean> transientFieldChecker,
			Function<MethodDetails,Boolean> transientMethodChecker,
			ClassDetails classDetails,
			AccessType classLevelAccessType,
			CategorizationContext processingContext) {
		assert classLevelAccessType != null;

		final LinkedHashMap<String,MemberDetails> results = new LinkedHashMap<>();

		processAttributeLevelAccess(
				(attributeName, member) -> {
					final var existing = results.put( attributeName, member );
					if ( existing != null ) {
						// a field and a property accessor of the one class,
						// each explicitly made persistent with @Access
						throw DuplicateAttributeValidator.duplicate(
								"Class '" + classDetails.getName() + "'",
								attributeName,
								existing,
								member
						);
					}
				},
				transientFieldChecker,
				transientMethodChecker,
				classDetails,
				processingContext
		);

		final var getterMethods = new LinkedHashMap<String, MethodDetails>();
		results.forEach( (name, member) -> {
			if ( member instanceof MethodDetails method ) {
				getterMethods.put( name, method );
			}
		} );

		processClassLevelAccess(
				results::containsKey,
				getterMethods,
				results::put,
				transientFieldChecker,
				transientMethodChecker,
				classDetails,
				classLevelAccessType,
				processingContext
		);

		return new ArrayList<>( results.values() );
	}

	private <M extends MemberDetails> void processAttributeLevelAccess(
			BiConsumer<String,MemberDetails> memberConsumer,
			Function<FieldDetails,Boolean> transientFieldChecker,
			Function<MethodDetails,Boolean> transientMethodChecker,
			ClassDetails classDetails,
			CategorizationContext processingContext) {
		final List<FieldDetails> fields = classDetails.getFields();
		for ( int i = 0; i < fields.size(); i++ ) {
			final FieldDetails fieldDetails = fields.get( i );
			processAttributeLevelAccessMember( fieldDetails, memberConsumer, transientFieldChecker, classDetails, processingContext );
		}

		final List<MethodDetails> methods = classDetails.getMethods();
		for ( int i = 0; i < methods.size(); i++ ) {
			final MethodDetails methodDetails = methods.get( i );
			processAttributeLevelAccessMember( methodDetails, memberConsumer, transientMethodChecker, classDetails, processingContext );
		}
	}

	private <M extends MemberDetails> void processAttributeLevelAccessMember(
			M memberDetails,
			BiConsumer<String,MemberDetails> memberConsumer,
			Function<M,Boolean> transiencyChecker,
			ClassDetails classDetails,
			CategorizationContext processingContext) {
		final Access access = memberDetails.getDirectAnnotationUsage( Access.class );
		if ( access == null  ) {
			return;
		}

		final String attributeName = memberDetails.resolveAttributeName();
		if ( attributeName == null ) {
			return;
		}

		if ( !memberDetails.isPersistable() ) {
			return;
		}

		if ( transiencyChecker.apply( memberDetails ) ) {
			return;
		}

		memberConsumer.accept( attributeName, memberDetails );
	}

	private void processClassLevelAccess(
			Function<String,Boolean> alreadyProcessedChecker,
			LinkedHashMap<String, MethodDetails> getterMethods,
			BiConsumer<String, MemberDetails> memberConsumer,
			Function<FieldDetails,Boolean> transientFieldChecker,
			Function<MethodDetails,Boolean> transientMethodChecker,
			ClassDetails classDetails,
			AccessType classLevelAccessType,
			@SuppressWarnings("unused") CategorizationContext processingContext
	) {
		if ( classLevelAccessType == AccessType.FIELD ) {
			final List<FieldDetails> fields = classDetails.getFields();
			for ( int i = 0; i < fields.size(); i++ ) {
				final FieldDetails fieldDetails = fields.get( i );
				if ( !fieldDetails.isPersistable() ) {
					// the field cannot be a persistent attribute
					continue;
				}

				final String attributeName = fieldDetails.resolveAttributeName();
				if ( alreadyProcessedChecker.apply( attributeName ) ) {
					continue;
				}

				if ( transientFieldChecker.apply( fieldDetails ) ) {
					// the field is @Transient
					continue;
				}

				memberConsumer.accept( attributeName, fieldDetails );
			}
		}
		else {
			assert classLevelAccessType == AccessType.PROPERTY;
			final List<MethodDetails> methods = classDetails.getMethods();
			for ( int i = 0; i < methods.size(); i++ ) {
				final MethodDetails methodDetails = methods.get( i );
				if ( !methodDetails.isPersistable() ) {
					continue;
				}

				if ( transientMethodChecker.apply( methodDetails ) ) {
					continue;
				}
				final String attributeName = methodDetails.resolveAttributeName();
				final var previous = getterMethods.get( attributeName );
				if ( previous != null && previous != methodDetails ) {
					throw new MappingException(
							"Ambiguous persistent property methods declared by '" + classDetails.getName()
									+ "': '" + previous.getName() + "' and '" + methodDetails.getName()
									+ "' (mark one '@Transient')"
					);
				}
				if ( alreadyProcessedChecker.apply( attributeName ) ) {
					continue;
				}
				getterMethods.put( attributeName, methodDetails );
				memberConsumer.accept( attributeName, methodDetails );
			}
		}
	}
}

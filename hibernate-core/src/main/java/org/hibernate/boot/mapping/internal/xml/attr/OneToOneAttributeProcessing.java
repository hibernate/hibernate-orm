package org.hibernate.boot.mapping.internal.xml.attr;

import org.hibernate.boot.jaxb.mapping.spi.JaxbOneToOneImpl;
import org.hibernate.boot.models.HibernateAnnotations;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.models.XmlAnnotations;
import org.hibernate.boot.models.annotations.internal.OneToOneJpaAnnotation;
import org.hibernate.boot.models.annotations.internal.LegacyOneToOneXmlAnnotation;
import org.hibernate.boot.models.annotations.internal.PropertyRefAnnotation;
import org.hibernate.boot.models.annotations.internal.TargetXmlAnnotation;
import org.hibernate.boot.mapping.internal.xml.XmlProcessingHelper;
import org.hibernate.boot.mapping.internal.xml.db.JoinColumnProcessing;
import org.hibernate.boot.mapping.internal.xml.db.TableProcessing;
import org.hibernate.boot.mapping.internal.xml.XmlDocumentContext;
import org.hibernate.internal.util.StringHelper;
import org.hibernate.models.spi.MutableClassDetails;
import org.hibernate.models.spi.MutableMemberDetails;

import jakarta.persistence.AccessType;

import static org.hibernate.boot.mapping.internal.xml.XmlAnnotationHelper.applyCascading;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyAccess;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyAttributeAccessor;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyExcludeFromVersioning;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyFetching;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyOnDelete;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyOptimisticLock;
import static org.hibernate.boot.mapping.internal.xml.attr.CommonAttributeProcessing.applyOptionality;
import static org.hibernate.internal.util.NullnessHelper.coalesce;

/**
 * @author Steve Ebersole
 */
public class OneToOneAttributeProcessing {

	@SuppressWarnings("UnusedReturnValue")
	public static MutableMemberDetails processOneToOneAttribute(
			JaxbOneToOneImpl jaxbOneToOne,
			MutableClassDetails declarer,
			AccessType classAccessType,
			XmlDocumentContext xmlDocumentContext) {
		final AccessType accessType = coalesce( jaxbOneToOne.getAccess(), classAccessType );
		final MutableMemberDetails memberDetails = XmlProcessingHelper.getAttributeMember(
				jaxbOneToOne.getName(),
				accessType,
				declarer
		);

		final OneToOneJpaAnnotation oneToOneAnn = applyOneToOne(
				memberDetails,
				accessType,
				jaxbOneToOne,
				xmlDocumentContext
		);

		applyMappedBy( memberDetails, jaxbOneToOne, oneToOneAnn, xmlDocumentContext );
		applyTarget( memberDetails, jaxbOneToOne, oneToOneAnn, xmlDocumentContext );
		applyCascading( jaxbOneToOne.getCascade(), oneToOneAnn, xmlDocumentContext );
		applyOnDelete( jaxbOneToOne.getOnDelete(), memberDetails, xmlDocumentContext );

		TableProcessing.transformJoinTable( jaxbOneToOne.getJoinTable(), memberDetails, xmlDocumentContext );
		JoinColumnProcessing.applyJoinColumnsOrFormulas( jaxbOneToOne.getJoinColumnOrJoinFormula(), memberDetails, xmlDocumentContext );
		JoinColumnProcessing.applyPrimaryKeyJoinColumns(
				jaxbOneToOne.getPrimaryKeyJoinColumn(),
				jaxbOneToOne.getPrimaryKeyForeignKey(),
				memberDetails,
				xmlDocumentContext
		);

		if ( jaxbOneToOne.getPropertyRef() != null ) {
			final PropertyRefAnnotation propertyRefUsage = (PropertyRefAnnotation) memberDetails.applyAnnotationUsage(
					HibernateAnnotations.PROPERTY_REF,
					xmlDocumentContext.getModelBuildingContext()
			);
			propertyRefUsage.value( jaxbOneToOne.getPropertyRef().getName() );
		}

		if ( jaxbOneToOne.isId() == Boolean.TRUE ) {
			memberDetails.applyAnnotationUsage(
					JpaAnnotations.ID,
					xmlDocumentContext.getModelBuildingContext()
			);
		}

		CommonAttributeProcessing.applyMapsId( jaxbOneToOne.getMapsId(), memberDetails, xmlDocumentContext );

		return memberDetails;
	}

	private static OneToOneJpaAnnotation applyOneToOne(
			MutableMemberDetails memberDetails,
			AccessType accessType,
			JaxbOneToOneImpl jaxbOneToOne,
			XmlDocumentContext xmlDocumentContext) {
		OneToOneJpaAnnotation annotation = (OneToOneJpaAnnotation) memberDetails.applyAnnotationUsage(
				JpaAnnotations.ONE_TO_ONE,
				xmlDocumentContext.getModelBuildingContext()
		);

		if ( Integer.parseInt( xmlDocumentContext.getXmlDocument().getSourceVersion().split( "\\." )[0] ) < 8 ) {
			annotation = new LegacyOneToOneXmlAnnotation( annotation, xmlDocumentContext.getModelBuildingContext() );
			memberDetails.addAnnotationUsage( annotation );
		}

		applyAccess( accessType, memberDetails, xmlDocumentContext );
		applyAttributeAccessor( jaxbOneToOne, memberDetails, xmlDocumentContext );
		applyFetching( jaxbOneToOne, memberDetails, annotation, xmlDocumentContext );
		applyOptionality( jaxbOneToOne, annotation, xmlDocumentContext );
		applyOptimisticLock( jaxbOneToOne, memberDetails, xmlDocumentContext );
		applyExcludeFromVersioning( jaxbOneToOne, memberDetails, xmlDocumentContext );

		if ( jaxbOneToOne.isOrphanRemoval() != null ) {
			annotation.orphanRemoval( jaxbOneToOne.isOrphanRemoval() );
		}

		return annotation;
	}

	private static void applyMappedBy(
			MutableMemberDetails memberDetails,
			JaxbOneToOneImpl jaxbOneToOne,
			OneToOneJpaAnnotation oneToOneAnn,
			XmlDocumentContext xmlDocumentContext) {
		if ( StringHelper.isNotEmpty( jaxbOneToOne.getMappedBy() ) ) {
			oneToOneAnn.mappedBy( jaxbOneToOne.getMappedBy() );
		}
	}

	private static void applyTarget(
			MutableMemberDetails memberDetails,
			JaxbOneToOneImpl jaxbOneToOne,
			OneToOneJpaAnnotation oneToOneAnn,
			XmlDocumentContext xmlDocumentContext) {
		final String targetEntityName = jaxbOneToOne.getTargetEntity();
		if ( StringHelper.isEmpty( targetEntityName ) ) {
			return;
		}

		final TargetXmlAnnotation annotation = (TargetXmlAnnotation) memberDetails.applyAnnotationUsage(
				XmlAnnotations.TARGET,
				xmlDocumentContext.getModelBuildingContext()
		);
		annotation.value( xmlDocumentContext.resolveTargetEntityName( targetEntityName ) );
	}

}

package org.hibernate.orm.test.boot.models.bind.embeddable;

import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.AppliedMappingPart;
import org.hibernate.mapping.Bag;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Join;
import org.hibernate.mapping.List;
import org.hibernate.mapping.ManyToOne;
import org.hibernate.mapping.OneToOne;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Set;
import org.hibernate.boot.mapping.internal.jpa.JpaStaticMetamodelInjectionSource;
import org.hibernate.boot.mapping.internal.model.AttributeDeclarationBinding;
import org.hibernate.boot.mapping.internal.model.AttributeUsageBinding;
import org.hibernate.boot.mapping.internal.model.AppliedEmbeddableMapping;
import org.hibernate.boot.mapping.internal.model.BasicValueIntent;
import org.hibernate.boot.mapping.internal.model.CollectionValueIntent;
import org.hibernate.boot.mapping.internal.model.ComponentMemberBinding;
import org.hibernate.boot.mapping.internal.model.EmbeddableAttributeDeclarationBinding;
import org.hibernate.boot.mapping.internal.model.EmbeddedValueIntent;
import org.hibernate.boot.mapping.internal.model.ToOneValueIntent;
import org.hibernate.boot.mapping.internal.sources.ComponentSource;
import org.hibernate.metamodel.internal.EmbeddableHandoffResolver;
import org.hibernate.metamodel.internal.AttributeUsageHandoff;
import org.hibernate.boot.serial.internal.RuntimeMappingHandoffSnapshot;
import org.hibernate.orm.test.boot.models.bind.BindingTestingHelper;
import org.hibernate.boot.mapping.spi.DeclarationRole;
import org.hibernate.boot.mapping.spi.MappingRole;

import org.hibernate.annotations.Collate;
import org.hibernate.annotations.EmbeddedTable;
import org.hibernate.annotations.Formula;
import org.hibernate.boot.models.AttributeNature;
import org.hibernate.metamodel.CollectionClassification;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.hibernate.internal.util.StringHelper.unqualify;

/**
 * @author Steve Ebersole
 */
public class EmbeddableBindingTests {
	@Test
	@ServiceRegistry
	void testEmbeddableMappedSuperclassStaticMetamodelPlan(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var source = context.getBindingState()
							.getBootBindingModel()
							.staticMetamodelInjectionSource();
					assertThat( source.managedTypes() )
							.filteredOn( (type) -> type.javaType() == org.hibernate.orm.test.metamodel.Measurement.class )
							.singleElement()
							.satisfies( (type) -> assertThat( type.fieldNames() ).contains( "unit" ) );
					assertThat( source.managedTypes() )
							.filteredOn( (type) -> type.javaType() == org.hibernate.orm.test.metamodel.Height.class )
							.singleElement()
							.satisfies( (type) -> assertThat( type.fieldNames() ).contains( "height" ) );
					assertThat( source.managedTypes() )
							.filteredOn( (type) -> type.javaType() == org.hibernate.orm.test.metamodel.Weight.class )
							.singleElement()
							.satisfies( (type) -> assertThat( type.fieldNames() ).contains( "weight" ) );
				},
				scope.getRegistry(),
				org.hibernate.orm.test.metamodel.Person.class,
				org.hibernate.orm.test.metamodel.Height.class,
				org.hibernate.orm.test.metamodel.Measurement.class,
				org.hibernate.orm.test.metamodel.WeightClass.class,
				org.hibernate.orm.test.metamodel.Weight.class
		);
	}

	@Test
	@ServiceRegistry
	void testComponentMemberBindingFacts(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var contribution = context.getBindingState().getBootBindingModel()
							.embeddableContributions()
							.stream()
							.filter( (candidate) -> candidate.componentType().getName().equals( ComponentFacts.class.getName() ) )
							.findFirst()
							.orElseThrow();

					final ComponentMemberBinding city = componentMember( contribution.members(), "city" );
					assertThat( city.nature() ).isEqualTo( AttributeNature.BASIC );
					assertThat( city ).isInstanceOf( AttributeUsageBinding.class );
					assertThat( city ).isNotInstanceOf( AttributeDeclarationBinding.class );
					assertThat( city.declaration() ).isInstanceOf( EmbeddableAttributeDeclarationBinding.class );
					assertThat( city.declaration().attributeName() ).isEqualTo( "city" );
					assertThat( city.valueIntent() ).isSameAs( city.basicValueIntent() );
					assertThat( city.basicValueIntent().columnSource().name() ).isEqualTo( "home_city" );

					final ComponentMemberBinding code = componentMember( contribution.members(), "code" );
					assertThat( code.basicValueIntent().conversion() ).isNotNull();

					final ComponentMemberBinding formula = componentMember( contribution.members(), "cityFormula" );
					assertThat( formula.basicValueIntent().isFormula() ).isTrue();
					assertThat( formula.basicValueIntent().formulaExpression() ).isEqualTo( "upper(city)" );

					final ComponentMemberBinding collated = componentMember( contribution.members(), "collated" );
					assertThat( collated.collation() ).isEqualTo( "ucs_basic" );

					final ComponentMemberBinding country = componentMember( contribution.members(), "country" );
					assertThat( country.nature() ).isEqualTo( AttributeNature.TO_ONE );
					assertThat( country.associationOverride() ).isNotNull();
					assertThat( country.valueIntent() ).isSameAs( country.toOneValueIntent() );
					assertThat( country.toOneValueIntent().memberType().determineRawClass().toJavaClass() )
							.isEqualTo( Country.class );
					assertThat( country.toOneValueIntent().path() ).isEqualTo( "country" );
					assertThat( country.toOneValueIntent().fullPath() ).isEqualTo( "facts.country" );
					assertThat( country.toOneValueIntent().associationOverride() ).isNotNull();

					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( ComponentFactsEntity.class.getName() );
					final Component facts = (Component) entityBinding.getProperty( "facts" ).getValue();
					final MappingRole factsRole = MappingRole.entity( ComponentFactsEntity.class.getName() )
							.appendAttribute( "facts" );
					assertThat( facts.getMappingRole() ).isEqualTo( factsRole );
					assertThat( facts.getProperty( "city" ).getMappingRole() )
							.isEqualTo( factsRole.appendAttribute( "city" ) );
					assertThat( ( (AppliedMappingPart) facts.getProperty( "city" ).getValue() ).getMappingRole() )
							.isEqualTo( factsRole.appendAttribute( "city" ) );
					assertThat( facts.getProperty( "city" ).getDeclarationRole() )
							.isEqualTo( new DeclarationRole( ComponentFacts.class.getName(), "city" ) );
					final var appliedCity = context.getBindingState().getBootBindingModel()
							.getAppliedAttributeMapping( factsRole.appendAttribute( "city" ) );
					assertThat( appliedCity ).isNotNull();
					assertThat( appliedCity.usage() ).isSameAs( city );
					assertThat( appliedCity.declaration() ).isSameAs( city.declaration() );
					assertThat( appliedCity.containerRole() ).isEqualTo( factsRole );
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final var staticMetamodelSource = bootBindingModel.staticMetamodelInjectionSource();
					final var embeddableMetamodelReference = staticMetamodelSource.managedTypes()
							.stream()
							.filter( (candidate) -> candidate.javaType() == ComponentFacts.class )
							.findFirst()
							.orElseThrow();
					assertThat( embeddableMetamodelReference.fieldNames() )
							.containsExactlyInAnyOrder( "city", "code", "cityFormula", "collated", "country" );
					assertThat( embeddableMetamodelReference.fields() )
							.allSatisfy( (field) -> {
								assertThat( field )
										.isInstanceOf(
												JpaStaticMetamodelInjectionSource.EmbeddableDeclaredAttributeFieldReference.class
										);
								assertThat( field.role() )
										.isEqualTo(
												JpaStaticMetamodelInjectionSource.FieldRole.EMBEDDABLE_DECLARED_ATTRIBUTE
										);
							} );
					final var appliedFacts = bootBindingModel.getAppliedEmbeddableMapping( factsRole );
					assertThat( appliedFacts ).isNotNull();
					assertThat( appliedFacts.contribution() ).isSameAs( contribution );
					assertThat( appliedFacts.componentType().toJavaClass() ).isEqualTo( ComponentFacts.class );
					assertThat( appliedFacts.findAttribute( "city" ) ).isSameAs( appliedCity );
					assertThat( appliedFacts.attributes() ).contains( appliedCity );
					assertThatThrownBy( () -> bootBindingModel.addAppliedEmbeddableMapping(
							new AppliedEmbeddableMapping(
									appliedFacts.contribution(),
									appliedFacts.role(),
									appliedFacts.attributes()
							)
					) )
							.isInstanceOf( IllegalStateException.class )
							.hasMessageContaining( factsRole.getFullPath() );
					assertThat( facts.getProperty( "city" ).getValue().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "home_city" );
					assertThat( ( (BasicValue) facts.getProperty( "code" ).getValue() )
							.getJpaAttributeConverterDescriptor() ).isNotNull();
					assertThat( ( (BasicValue) facts.getProperty( "cityFormula" ).getValue() )
							.getSelectables().get( 0 ).getText() ).isEqualTo( "upper(city)" );
					assertThat( ( (ManyToOne) facts.getProperty( "country" ).getValue() )
							.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_fk" );
				},
				scope.getRegistry(),
				Country.class,
				ComponentFactsEntity.class
		);
	}

	private static ComponentMemberBinding componentMember(
			java.util.List<ComponentMemberBinding> members,
			String attributeName) {
		return members.stream()
				.filter( (member) -> member.attributeName().equals( attributeName ) )
				.findFirst()
				.orElseThrow();
	}

	@Test
	@ServiceRegistry
	void testComponentPluralMemberValueIntents(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var contribution = context.getBindingState().getBootBindingModel()
							.embeddableContributions()
							.stream()
							.filter( (candidate) -> candidate.componentType().getName().equals( ComponentPluralFacts.class.getName() ) )
							.findFirst()
							.orElseThrow();

					final ComponentMemberBinding labels = componentMember( contribution.members(), "labels" );
					assertThat( labels.nature() ).isEqualTo( AttributeNature.ELEMENT_COLLECTION );
					assertThat( labels.valueIntent() ).isSameAs( labels.collectionValueIntent() );
					assertThat( labels.collectionValueIntent().classification() ).isEqualTo( CollectionClassification.LIST );
					assertThat( labels.collectionValueIntent().elementIntent() ).isInstanceOf( BasicValueIntent.class );
					assertThat( labels.collectionValueIntent().indexIntent() ).isInstanceOf( BasicValueIntent.class );
					assertThat( labels.collectionValueIntent().sourceRole() ).isEqualTo( "facts.labels" );
					assertThat( labels.collectionValueIntent().attributePath() ).isEqualTo( "labels" );

					final ComponentMemberBinding parts = componentMember( contribution.members(), "parts" );
					assertThat( parts.nature() ).isEqualTo( AttributeNature.ELEMENT_COLLECTION );
					assertThat( parts.collectionValueIntent().elementIntent() ).isInstanceOf( EmbeddedValueIntent.class );

					final ComponentMemberBinding children = componentMember( contribution.members(), "children" );
					assertThat( children.nature() ).isEqualTo( AttributeNature.ONE_TO_MANY );
					assertThat( children.collectionValueIntent().elementIntent() ).isInstanceOf( ToOneValueIntent.class );

					final ComponentMemberBinding tags = componentMember( contribution.members(), "tags" );
					final CollectionValueIntent tagsIntent = tags.collectionValueIntent();
					assertThat( tags.nature() ).isEqualTo( AttributeNature.MANY_TO_MANY );
					assertThat( tagsIntent.elementIntent() ).isInstanceOf( ToOneValueIntent.class );
					assertThat( tagsIntent.classification() ).isEqualTo( CollectionClassification.SET );

					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( ComponentPluralOwner.class.getName() );
					final Component facts = (Component) entityBinding.getProperty( "facts" ).getValue();
					final org.hibernate.mapping.Collection labelsCollection =
							(org.hibernate.mapping.Collection) facts.getProperty( "labels" ).getValue();
					final org.hibernate.mapping.Collection partsCollection =
							(org.hibernate.mapping.Collection) facts.getProperty( "parts" ).getValue();
					final org.hibernate.mapping.Collection childrenCollection =
							(org.hibernate.mapping.Collection) facts.getProperty( "children" ).getValue();
					final org.hibernate.mapping.Collection tagsCollection =
							(org.hibernate.mapping.Collection) facts.getProperty( "tags" ).getValue();

					assertThat( labelsCollection ).isInstanceOf( List.class );
					assertThat( labelsCollection.getRole() ).isEqualTo( ComponentPluralOwner.class.getName() + ".facts.labels" );
					assertThat( facts.getProperty( "labels" ).getMappingRole() )
							.isEqualTo( MappingRole.entity( ComponentPluralOwner.class.getName() )
									.appendAttribute( "facts" )
									.appendAttribute( "labels" ) );
					assertThat( labelsCollection.getMappingRole() )
							.isEqualTo( MappingRole.collection( labelsCollection.getRole() ) );
					assertThat( ( (AppliedMappingPart) labelsCollection.getElement() ).getMappingRole() )
							.isEqualTo( MappingRole.collection( labelsCollection.getRole() )
									.append( MappingRole.PartKind.ELEMENT ) );
					assertThat( ( (AppliedMappingPart) ( (List) labelsCollection ).getIndex() ).getMappingRole() )
							.isEqualTo( MappingRole.collection( labelsCollection.getRole() )
									.append( MappingRole.PartKind.INDEX ) );
					assertThat( context.getMetadataCollector().getCollectionBinding( labelsCollection.getRole() ) )
							.isSameAs( labelsCollection );
					assertThat( partsCollection ).isInstanceOf( List.class );
					assertThat( partsCollection.getRole() ).isEqualTo( ComponentPluralOwner.class.getName() + ".facts.parts" );
					assertThat( childrenCollection ).isInstanceOf( Bag.class );
					assertThat( childrenCollection.getRole() ).isEqualTo( ComponentPluralOwner.class.getName() + ".facts.children" );
					assertThat( tagsCollection ).isInstanceOf( Set.class );
					assertThat( tagsCollection.getRole() ).isEqualTo( ComponentPluralOwner.class.getName() + ".facts.tags" );
				},
				scope.getRegistry(),
				ComponentPluralOwner.class,
				ComponentPluralChild.class,
				ComponentPluralTag.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedValueEmbeddablePluralMember(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var contribution = context.getBindingState().getBootBindingModel()
							.embeddableContributions()
							.stream()
							.filter( (candidate) -> candidate.componentType().getName().equals( NestedComponentPluralDetails.class.getName() ) )
							.findFirst()
							.orElseThrow();
					final ComponentMemberBinding labels = componentMember( contribution.members(), "labels" );

					assertThat( labels.nature() ).isEqualTo( AttributeNature.ELEMENT_COLLECTION );
					assertThat( labels.collectionValueIntent().classification() ).isEqualTo( CollectionClassification.LIST );
					assertThat( labels.collectionValueIntent().sourceRole() ).isEqualTo( "facts.details.labels" );

					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedComponentPluralOwner.class.getName() );
					final Component facts = (Component) entityBinding.getProperty( "facts" ).getValue();
					final Component details = (Component) facts.getProperty( "details" ).getValue();
					final org.hibernate.mapping.Collection labelsCollection =
							(org.hibernate.mapping.Collection) details.getProperty( "labels" ).getValue();
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final var appliedFacts =
							bootBindingModel.getAppliedEmbeddableMapping( facts.getMappingRole() );
					final var appliedDetails =
							bootBindingModel.getAppliedEmbeddableMapping( details.getMappingRole() );

					assertThat( labelsCollection ).isInstanceOf( List.class );
					assertThat( labelsCollection.getRole() )
							.isEqualTo( NestedComponentPluralOwner.class.getName() + ".facts.details.labels" );
					assertThat( context.getMetadataCollector().getCollectionBinding( labelsCollection.getRole() ) )
							.isSameAs( labelsCollection );
					assertThat( appliedFacts ).isNotNull();
					assertThat( appliedDetails ).isNotNull();
					assertThat( appliedFacts.findAttribute( "details" ).role() )
							.isEqualTo( details.getMappingRole() );
					assertThat( appliedDetails.role() )
							.isEqualTo( appliedFacts.findAttribute( "details" ).role() );
					assertThat( appliedDetails.findAttribute( "labels" ).usage() ).isSameAs( labels );
				},
				scope.getRegistry(),
				NestedComponentPluralOwner.class
		);
	}

	@Test
	@ServiceRegistry
	void testEmbeddedIdentifierRejectsPluralMember(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> BindingTestingHelper.checkDomainModel(
				(context) -> {
				},
				scope.getRegistry(),
				EmbeddedIdentifierWithPluralEntity.class
		) )
				.isInstanceOf( org.hibernate.AnnotationException.class )
				.hasMessageContaining( "embeddables used as entity identifiers may not contain plural attributes" );
	}

	@Test
	@ServiceRegistry
	void testEmbeddedIdentifierRejectsUnannotatedPluralMember(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> BindingTestingHelper.checkDomainModel(
				(context) -> {
				},
				scope.getRegistry(),
				EmbeddedIdentifierWithUnannotatedPluralEntity.class
		) )
				.isInstanceOf( org.hibernate.AnnotationException.class )
				.hasMessageContaining( "Embeddable identifier member 'id.labels' is collection-valued" )
				.hasMessageContaining( "embeddables used as entity identifiers may not contain plural attributes" );
	}

	@Test
	@ServiceRegistry
	void testEmbeddedIdentifierRejectsNestedPluralMember(ServiceRegistryScope scope) {
		assertThatThrownBy( () -> BindingTestingHelper.checkDomainModel(
				(context) -> {
				},
				scope.getRegistry(),
				EmbeddedIdentifierWithNestedPluralEntity.class
		) )
				.isInstanceOf( org.hibernate.AnnotationException.class )
				.hasMessageContaining( "Embeddable identifier member 'id.nested.labels' is collection-valued" )
				.hasMessageContaining( "embeddables used as entity identifiers may not contain plural attributes" );
	}

	@Test
	@ServiceRegistry
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void testEmbeddedIdentifierAssociationWithJoinTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( EmbeddedIdentifierWithJoinTableAssociationEntity.class.getName() );
					final Component identifier = (Component) entityBinding.getIdentifier();
					final ManyToOne country = (ManyToOne) identifier.getProperty( "country" ).getValue();
					final Join join = entityBinding.getJoins().get( 0 );

					assertThat( join.getTable().getName() ).isEqualTo( "embedded_id_country_links" );
					assertThat( join.getKey().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "owner_country_id" );
					assertThat( country.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( join.getTable().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.contains( "country_id", "owner_country_id" );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_id" );
				},
				scope.getRegistry(),
				Country.class,
				EmbeddedIdentifierWithJoinTableAssociationEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testEmbeddedIdentifierInverseOneToOneAssociation(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( EmbeddedIdentifierWithInverseOneToOneEntity.class.getName() );
					final Component identifier = (Component) entityBinding.getIdentifier();
					final OneToOne owner = (OneToOne) identifier.getProperty( "owner" ).getValue();

					assertThat( owner.getReferencedEntityName() )
							.isEqualTo( EmbeddedIdentifierInverseOneToOneOwner.class.getName() );
					assertThat( owner.getMappedByProperty() ).isEqualTo( "dependent" );
					assertThat( owner.isConstrained() ).isTrue();
					assertThat( owner.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "owner_id" );
				},
				scope.getRegistry(),
				EmbeddedIdentifierInverseOneToOneOwner.class,
				EmbeddedIdentifierWithInverseOneToOneEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testGenericMappedSuperclassMemberResolvesAtEmbeddedSite(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var contribution = context.getBindingState().getBootBindingModel()
							.embeddableContributions()
							.stream()
							.filter( (candidate) -> candidate.componentType().getName().equals( GenericAmount.class.getName() ) )
							.findFirst()
							.orElseThrow();

					final ComponentMemberBinding amount = componentMember( contribution.members(), "amount" );
					assertThat( amount ).isInstanceOf( AttributeUsageBinding.class );
					assertThat( amount ).isNotInstanceOf( AttributeDeclarationBinding.class );
					assertThat( amount.declaration().attributeName() ).isEqualTo( "amount" );
					assertThat( amount.resolvedType().determineRawClass().toJavaClass() )
							.isEqualTo( java.math.BigDecimal.class );
					assertThat( amount.path() ).isEqualTo( "amount" );
					assertThat( amount.fullPath() ).isEqualTo( "price.amount" );

					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( GenericAmountEntity.class.getName() );
					final Component component = (Component) entityBinding.getProperty( "price" ).getValue();
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final var appliedEmbeddable =
							bootBindingModel.getAppliedEmbeddableMapping( component.getMappingRole() );
					assertThat( appliedEmbeddable.findAttribute( "amount" ).usage() )
							.isSameAs( amount );
					final var staticMetamodelSource = bootBindingModel.staticMetamodelInjectionSource();
					assertThat( staticMetamodelSource )
							.isEqualTo( JpaStaticMetamodelInjectionSource.from( bootBindingModel ) );
					assertThat( staticMetamodelSource.managedTypes() )
							.filteredOn( type -> type.javaType().equals( GenericAmount.class ) )
							.singleElement()
							.satisfies( type -> assertThat( type.fields() )
									.contains(
											new JpaStaticMetamodelInjectionSource.ConcreteGenericAttributeFieldReference(
													"amount"
											)
									) );
					assertHandoffMatches(
							new EmbeddableHandoffResolver(
									RuntimeMappingHandoffSnapshot.from( bootBindingModel, context.getMetadata() )
							).findMemberBinding( component, component.getProperty( "amount" ) ),
							amount
					);
				},
				scope.getRegistry(),
				GenericAmountEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testPolymorphicContributionOwnsSubtypeMembers(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( PolymorphicEmbeddableEntity.class.getName() );
					final Component component = (Component) entityBinding.getProperty( "value" ).getValue();
					final var contribution = bootBindingModel.embeddableContributions()
							.stream()
							.filter( candidate -> candidate.componentType().getName()
									.equals( PolymorphicValue.class.getName() ) )
							.findFirst()
							.orElseThrow();
					final var appliedMapping =
							bootBindingModel.getAppliedEmbeddableMapping( component.getMappingRole() );
					final var contributedMemberNames = contribution.members()
							.stream()
							.map( ComponentMemberBinding::attributeName )
							.toList();
					final var discriminatorSource = contribution.discriminator();

					assertThat( component.isPolymorphic() ).isTrue();
					assertThat( discriminatorSource.polymorphic() ).isTrue();
					assertThat( discriminatorSource.discriminatorColumn().name() )
							.isEqualTo( "polymorphic_value_type" );
					assertThat( discriminatorSource.discriminatorValues() )
							.containsExactly(
									entry( unqualify( PolymorphicValue.class.getName() ), PolymorphicValue.class.getName() ),
									entry(
											unqualify( FirstPolymorphicValue.class.getName() ),
											FirstPolymorphicValue.class.getName()
									),
									entry(
											unqualify( SecondPolymorphicValue.class.getName() ),
											SecondPolymorphicValue.class.getName()
									)
							);
					assertThat( discriminatorSource.subclassToSuperclass() )
							.containsExactly(
									entry( FirstPolymorphicValue.class.getName(), PolymorphicValue.class.getName() ),
									entry( SecondPolymorphicValue.class.getName(), PolymorphicValue.class.getName() )
							);
					assertThat( component.getDiscriminatorValues() )
							.isEqualTo( discriminatorSource.discriminatorValues() );
					assertThat( component.getSubclassToSuperclass() )
							.isEqualTo( discriminatorSource.subclassToSuperclass() );
					assertThat( ( (AppliedMappingPart) component.getDiscriminator() ).getMappingRole() )
							.isEqualTo( component.getMappingRole().append( MappingRole.PartKind.DISCRIMINATOR ) );
					assertThat( contributedMemberNames )
							.containsExactlyInAnyOrder( "baseValue", "firstValue", "secondValue" );
					assertThat( contribution.members() )
							.extracting( member -> member.declaringType().getName() )
							.containsExactlyInAnyOrder(
									PolymorphicValue.class.getName(),
									FirstPolymorphicValue.class.getName(),
									SecondPolymorphicValue.class.getName()
							);
					assertThat( appliedMapping.contribution() ).isSameAs( contribution );
					assertThat( appliedMapping.attributes() )
							.extracting( mapping -> mapping.usage().attributeName() )
							.containsExactlyElementsOf( contributedMemberNames );
					assertThat( appliedMapping.attributes() )
							.extracting( mapping -> mapping.role() )
							.containsExactlyElementsOf(
									contributedMemberNames.stream()
											.map( component.getMappingRole()::appendAttribute )
											.toList()
							);
				},
				scope.getRegistry(),
				PolymorphicValue.class,
				FirstPolymorphicValue.class,
				SecondPolymorphicValue.class,
				PolymorphicEmbeddableEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testGenericMappedSuperclassAndPolymorphicSubtypeShareAppliedMapping(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( GenericPolymorphicEmbeddableEntity.class.getName() );
					final Component component = (Component) entityBinding.getProperty( "value" ).getValue();
					final var contribution = bootBindingModel.embeddableContributions()
							.stream()
							.filter( candidate -> candidate.componentType().getName()
									.equals( GenericPolymorphicValue.class.getName() ) )
							.findFirst()
							.orElseThrow();
					final var appliedMapping =
							bootBindingModel.getAppliedEmbeddableMapping( component.getMappingRole() );
					final ComponentMemberBinding amount = componentMember( contribution.members(), "amount" );
					final ComponentMemberBinding subtypeValue =
							componentMember( contribution.members(), "subtypeValue" );

					assertThat( contribution.discriminator().polymorphic() ).isTrue();
					assertThat( contribution.discriminator().discriminatorColumn().name() )
							.isEqualTo( "generic_polymorphic_type" );
					assertThat( contribution.members() )
							.extracting( ComponentMemberBinding::attributeName )
							.containsExactlyInAnyOrder( "amount", "baseValue", "subtypeValue" );
					assertThat( amount ).isInstanceOf( AttributeUsageBinding.class );
					assertThat( amount.resolvedType().determineRawClass().toJavaClass() )
							.isEqualTo( java.math.BigDecimal.class );
					assertThat( subtypeValue.declaringType().getName() )
							.isEqualTo( GenericPolymorphicSubtype.class.getName() );
					assertThat( appliedMapping.contribution() ).isSameAs( contribution );
					assertThat( appliedMapping.findAttribute( "amount" ).usage() ).isSameAs( amount );
					assertThat( appliedMapping.findAttribute( "subtypeValue" ).usage() ).isSameAs( subtypeValue );

					final var resolver = new EmbeddableHandoffResolver(
							RuntimeMappingHandoffSnapshot.from( bootBindingModel, context.getMetadata() )
					);
					assertHandoffMatches(
							resolver.findMemberBinding( component, component.getProperty( "amount" ) ),
							amount
					);
					assertHandoffMatches(
							resolver.findMemberBinding( component, component.getProperty( "subtypeValue" ) ),
							subtypeValue
					);
				},
				scope.getRegistry(),
				GenericPolymorphicValue.class,
				GenericPolymorphicSubtype.class,
				GenericPolymorphicEmbeddableEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedPolymorphicDiscriminatorUsesNestedContribution(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedPolymorphicEntity.class.getName() );
					final Component container = (Component) entityBinding.getProperty( "container" ).getValue();
					final Component nested = (Component) container.getProperty( "nested" ).getValue();
					final var contribution = bootBindingModel.embeddableContributions()
							.stream()
							.filter( candidate -> candidate.componentType().getName()
									.equals( NestedPolymorphicValue.class.getName() ) )
							.findFirst()
							.orElseThrow();
					final var discriminatorSource = contribution.discriminator();

					assertThat( discriminatorSource.polymorphic() ).isTrue();
					assertThat( discriminatorSource.discriminatorColumn().name() )
							.isEqualTo( "nested_polymorphic_type" );
					assertThat( nested.isPolymorphic() ).isTrue();
					assertThat( nested.getDiscriminator() ).isNotNull();
					assertThat( nested.getDiscriminator().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "nested_polymorphic_type" );
					assertThat( ( (AppliedMappingPart) nested.getDiscriminator() ).getMappingRole() )
							.isEqualTo( nested.getMappingRole().append( MappingRole.PartKind.DISCRIMINATOR ) );
					assertThat( nested.getDiscriminatorValues() )
							.isEqualTo( discriminatorSource.discriminatorValues() );
					assertThat( nested.getSubclassToSuperclass() )
							.isEqualTo( discriminatorSource.subclassToSuperclass() );
					assertThat( bootBindingModel.getAppliedEmbeddableMapping( nested.getMappingRole() ).contribution() )
							.isSameAs( contribution );
				},
				scope.getRegistry(),
				NestedPolymorphicContainer.class,
				NestedPolymorphicValue.class,
				NestedPolymorphicSubtype.class,
				NestedPolymorphicEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testExplicitEmbedded(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( ExplicitEmbeddedEntity.class.getName() );
					final org.hibernate.mapping.Property property = entityBinding.getProperty( "address" );
					assertThat( property.getValue() ).isInstanceOf( Component.class );
					final Component component = (Component) property.getValue();

					assertThat( component.isFlattened() ).isFalse();
					assertThat( component.getComponentClassName() ).isEqualTo( Address.class.getName() );
					assertThat( component.getProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.containsExactly( "line1", "zipCode" );
					assertThat( component.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "line1", "zipCode" );

					final var contributions = context.getBindingState().getBootBindingModel()
							.embeddableContributions();
					assertThat( contributions ).hasSize( 1 );
					final var contribution = contributions.get( 0 );
					assertThat( contribution.kind() ).isEqualTo( ComponentSource.Kind.EMBEDDED_ATTRIBUTE );
					assertThat( contribution.sourceMember().resolveAttributeName() ).isEqualTo( "address" );
					assertThat( contribution.componentType().toJavaClass() ).isEqualTo( Address.class );
					assertThat( contribution.members() )
							.extracting( ComponentMemberBinding::attributeName )
							.containsExactly( "line1", "zipCode" );

					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final var appliedEmbeddable =
							bootBindingModel.getAppliedEmbeddableMapping( component.getMappingRole() );
					assertThat( appliedEmbeddable ).isNotNull();
					assertThat( appliedEmbeddable.contribution() ).isSameAs( contribution );
					assertThat( appliedEmbeddable.findAttribute( "line1" ).usage() )
							.isSameAs( componentMember( contribution.members(), "line1" ) );
					assertHandoffMatches(
							new EmbeddableHandoffResolver(
									RuntimeMappingHandoffSnapshot.from( bootBindingModel, context.getMetadata() )
							).findMemberBinding( component, component.getProperty( "line1" ) ),
							componentMember( contribution.members(), "line1" )
					);
				},
				scope.getRegistry(),
				ExplicitEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testImplicitEmbedded(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( ImplicitEmbeddedEntity.class.getName() );
					final org.hibernate.mapping.Property property = entityBinding.getProperty( "address" );
					assertThat( property.getValue() ).isInstanceOf( Component.class );
					final Component component = (Component) property.getValue();

					assertThat( component.getComponentClassName() ).isEqualTo( Address.class.getName() );
					assertThat( component.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "line1", "zipCode" );
				},
				scope.getRegistry(),
				ImplicitEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testExplicitAndImplicitEmbeddedShareDeclarationButNotApplication(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final PersistentClass explicitEntity = context.getMetadataCollector()
							.getEntityBinding( ExplicitEmbeddedEntity.class.getName() );
					final PersistentClass implicitEntity = context.getMetadataCollector()
							.getEntityBinding( ImplicitEmbeddedEntity.class.getName() );
					final Component explicitComponent =
							(Component) explicitEntity.getProperty( "address" ).getValue();
					final Component implicitComponent =
							(Component) implicitEntity.getProperty( "address" ).getValue();
					final var explicitApplication =
							bootBindingModel.getAppliedEmbeddableMapping( explicitComponent.getMappingRole() );
					final var implicitApplication =
							bootBindingModel.getAppliedEmbeddableMapping( implicitComponent.getMappingRole() );
					final var explicitLine = explicitApplication.findAttribute( "line1" );
					final var implicitLine = implicitApplication.findAttribute( "line1" );

					assertThat( bootBindingModel.embeddableContributions() ).hasSize( 2 );
					assertThat( bootBindingModel.embeddableContributions() )
							.extracting( contribution -> contribution.kind() )
							.containsOnly( ComponentSource.Kind.EMBEDDED_ATTRIBUTE );
					assertThat( bootBindingModel.embeddableContributions() )
							.extracting( contribution -> contribution.componentType().getName() )
							.containsOnly( Address.class.getName() );
					assertThat( explicitApplication.contribution() )
							.isNotSameAs( implicitApplication.contribution() );
					assertThat( explicitApplication.role() )
							.isEqualTo( MappingRole.entity( explicitEntity.getEntityName() ).appendAttribute( "address" ) );
					assertThat( implicitApplication.role() )
							.isEqualTo( MappingRole.entity( implicitEntity.getEntityName() ).appendAttribute( "address" ) );
					assertThat( explicitApplication.role() ).isNotEqualTo( implicitApplication.role() );
					assertThat( explicitLine.declaration() ).isSameAs( implicitLine.declaration() );
					assertThat( explicitLine.usage() ).isNotSameAs( implicitLine.usage() );
					assertThat( explicitLine.role() ).isNotEqualTo( implicitLine.role() );

					final var resolver = new EmbeddableHandoffResolver(
							RuntimeMappingHandoffSnapshot.from( bootBindingModel, context.getMetadata() )
					);
					assertHandoffMatches(
							resolver.findMemberBinding(
									explicitComponent,
									explicitComponent.getProperty( "line1" )
							),
							explicitLine.usage()
					);
					assertHandoffMatches(
							resolver.findMemberBinding(
									implicitComponent,
									implicitComponent.getProperty( "line1" )
							),
							implicitLine.usage()
					);
				},
				scope.getRegistry(),
				ExplicitEmbeddedEntity.class,
				ImplicitEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testAttributeOverride(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( OverrideEmbeddedEntity.class.getName() );
					final org.hibernate.mapping.Property property = entityBinding.getProperty( "address" );
					final Component component = (Component) property.getValue();

					assertThat( component.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "street", "postal_code" );
				},
				scope.getRegistry(),
				OverrideEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testEmbeddedOnSecondaryTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( SecondaryTableEmbeddedEntity.class.getName() );
					assertThat( entityBinding.getJoins() ).hasSize( 1 );
					final Join join = entityBinding.getJoins().get( 0 );
					final MappingRole joinRole = MappingRole.entity( SecondaryTableEmbeddedEntity.class.getName() )
							.append( MappingRole.PartKind.JOIN, join.getTable().getName() );
					assertThat( join.getMappingRole() ).isEqualTo( joinRole );
					assertThat( ( (AppliedMappingPart) join.getKey() ).getMappingRole() )
							.isEqualTo( joinRole.append( MappingRole.PartKind.KEY ) );
					assertThat( entityBinding.getUnjoinedProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.isEmpty();
					assertThat( join.getProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.containsExactly( "address" );

					final Component component = (Component) join.getProperties().get( 0 ).getValue();
					assertThat( component.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( component.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "street", "postal_code" );
				},
				scope.getRegistry(),
				SecondaryTableEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testEmbeddedTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( EmbeddedTableEntity.class.getName() );
					assertThat( entityBinding.getJoins() ).hasSize( 1 );
					final Join join = entityBinding.getJoins().get( 0 );
					assertThat( entityBinding.getUnjoinedProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.isEmpty();
					assertThat( join.getProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.containsExactly( "address" );

					final Component component = (Component) join.getProperties().get( 0 ).getValue();
					assertThat( component.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( component.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "line1", "zipCode" );
				},
				scope.getRegistry(),
				EmbeddedTableEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedEmbedded(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedEmbeddedEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					assertThat( address.getProperties() )
							.extracting( org.hibernate.mapping.Property::getName )
							.containsExactly( "line1", "location", "zipCode" );

					final Component location = (Component) address.getProperty( "location" ).getValue();
					assertThat( location.getComponentClassName() ).isEqualTo( Location.class.getName() );
					assertThat( location.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "city", "country" );
					assertThat( address.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "line1", "city", "country", "zipCode" );

					final var contributions = context.getBindingState().getBootBindingModel()
							.embeddableContributions();
					assertThat( contributions )
							.extracting( (contribution) -> contribution.componentType().getName() )
							.containsExactly( AddressWithLocation.class.getName(), Location.class.getName() );
					final ComponentMemberBinding locationMember = componentMember( contributions.get( 0 ).members(), "location" );
					assertThat( locationMember.nature() ).isEqualTo( AttributeNature.EMBEDDED );
					assertThat( locationMember.valueIntent() ).isSameAs( locationMember.embeddedValueIntent() );
					assertThat( locationMember.path() ).isEqualTo( "location" );
					assertThat( locationMember.namingPath().getFullPath() ).isEqualTo( "address.location" );
					assertThat( locationMember.fullPath() ).isEqualTo( "address.location" );
					assertThat( locationMember.embeddedValueIntent().memberType().determineRawClass().toJavaClass() )
							.isEqualTo( Location.class );
					assertThat( locationMember.embeddedValueIntent().path() ).isEqualTo( "location" );
					assertThat( locationMember.embeddedValueIntent().fullPath() ).isEqualTo( "address.location" );
					assertThat( contributions.get( 1 ).pathPrefix() ).isEqualTo( "location." );
					assertThat( contributions.get( 1 ).namingPathPrefix() ).isEqualTo( "address.location." );

					final var bootBindingModel = context.getBindingState().getBootBindingModel();
					final var appliedAddress =
							bootBindingModel.getAppliedEmbeddableMapping( address.getMappingRole() );
					final var appliedLocation =
							bootBindingModel.getAppliedEmbeddableMapping( location.getMappingRole() );
					assertThat( appliedAddress ).isNotNull();
					assertThat( appliedLocation ).isNotNull();
					assertThat( appliedAddress.contribution() ).isSameAs( contributions.get( 0 ) );
					assertThat( appliedLocation.contribution() ).isSameAs( contributions.get( 1 ) );
					assertThat( appliedAddress.findAttribute( "location" ).role() )
							.isEqualTo( appliedLocation.role() );
				},
				scope.getRegistry(),
				NestedEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedAttributeOverride(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedOverrideEmbeddedEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();

					assertThat( location.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "home_city", "home_country" );
					assertThat( address.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "line1", "home_city", "home_country", "zipCode" );
				},
				scope.getRegistry(),
				NestedOverrideEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedConvert(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedConvertEmbeddedEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();
					final BasicValue city = (BasicValue) location.getProperty( "city" ).getValue();
					final BasicValue country = (BasicValue) location.getProperty( "country" ).getValue();

					assertThat( city.getJpaAttributeConverterDescriptor() ).isNotNull();
					assertThat( country.getJpaAttributeConverterDescriptor() ).isNotNull();
				},
				scope.getRegistry(),
				NestedConvertEmbeddedEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testEmbeddedManyToOne(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( EmbeddedAssociationEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final ManyToOne country = (ManyToOne) address.getProperty( "country" ).getValue();

					assertThat( country.getReferencedEntityName() ).isEqualTo( Country.class.getName() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_id" );
				},
				scope.getRegistry(),
				Country.class,
				EmbeddedAssociationEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedAssociationOverride(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedAssociationOverrideEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();
					final ManyToOne country = (ManyToOne) location.getProperty( "country" ).getValue();

					assertThat( country.getReferencedEntityName() ).isEqualTo( Country.class.getName() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "home_country_id" );
				},
				scope.getRegistry(),
				Country.class,
				NestedAssociationOverrideEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedCompositeAssociationOverride(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedCompositeAssociationOverrideEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();
					final ManyToOne country = (ManyToOne) location.getProperty( "country" ).getValue();

					assertThat( country.getReferencedEntityName() ).isEqualTo( CompositeCountry.class.getName() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "home_country_code", "home_country_region" );
				},
				scope.getRegistry(),
				CompositeCountry.class,
				NestedCompositeAssociationOverrideEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testAssociationOverrideJoinTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( AssociationOverrideJoinTableEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final ManyToOne country = (ManyToOne) address.getProperty( "country" ).getValue();
					final Join join = entityBinding.getJoins().get( 0 );

					assertThat( join.getTable().getName() ).isEqualTo( "embedded_country_links" );
					assertThat( join.getKey().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "owner_id" );
					assertThat( country.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_id" );
				},
				scope.getRegistry(),
				Country.class,
				AssociationOverrideJoinTableEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedAssociationOverrideJoinTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedAssociationOverrideJoinTableEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();
					final ManyToOne country = (ManyToOne) location.getProperty( "country" ).getValue();
					final Join join = entityBinding.getJoins().get( 0 );

					assertThat( join.getTable().getName() ).isEqualTo( "nested_embedded_country_links" );
					assertThat( join.getKey().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "owner_id" );
					assertThat( country.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_id" );
				},
				scope.getRegistry(),
				Country.class,
				NestedAssociationOverrideJoinTableEntity.class
		);
	}

	@Test
	@ServiceRegistry
	void testNestedCompositeAssociationOverrideJoinTable(ServiceRegistryScope scope) {
		BindingTestingHelper.checkDomainModel(
				(context) -> {
					final PersistentClass entityBinding = context.getMetadataCollector()
							.getEntityBinding( NestedCompositeAssociationOverrideJoinTableEntity.class.getName() );
					final Component address = (Component) entityBinding.getProperty( "address" ).getValue();
					final Component location = (Component) address.getProperty( "location" ).getValue();
					final ManyToOne country = (ManyToOne) location.getProperty( "country" ).getValue();
					final Join join = entityBinding.getJoins().get( 0 );

					assertThat( join.getTable().getName() ).isEqualTo( "nested_embedded_composite_country_links" );
					assertThat( join.getKey().getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "owner_id" );
					assertThat( country.getColumnContainer() ).isSameAs( join.getTable() );
					assertThat( country.getColumns() )
							.extracting( org.hibernate.mapping.Column::getName )
							.containsExactly( "country_code", "country_region" );
				},
				scope.getRegistry(),
				CompositeCountry.class,
				NestedCompositeAssociationOverrideJoinTableEntity.class
		);
	}

	private static void assertHandoffMatches(
			AttributeUsageHandoff handoff,
			AttributeUsageBinding usage) {
		assertThat( handoff ).isNotNull();
		assertThat( handoff.member() ).isSameAs( usage.member() );
		assertThat( handoff.declaredType() ).isSameAs( usage.declaration().member().getType() );
		assertThat( handoff.usageType() ).isSameAs( usage.resolvedType() );
	}

	@Entity(name = "ExplicitEmbeddedEntity")
	@Table(name = "explicit_embedded")
	public static class ExplicitEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		private Address address;
	}

	@Entity(name = "ImplicitEmbeddedEntity")
	@Table(name = "implicit_embedded")
	public static class ImplicitEmbeddedEntity {
		@Id
		private Integer id;
		private Address address;
	}

	@Entity(name = "OverrideEmbeddedEntity")
	@Table(name = "override_embedded")
	public static class OverrideEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		@AttributeOverride(name = "line1", column = @Column(name = "street"))
		@AttributeOverride(name = "zipCode", column = @Column(name = "postal_code"))
		private Address address;
	}

	@Entity(name = "SecondaryTableEmbeddedEntity")
	@Table(name = "secondary_table_embedded")
	@SecondaryTable(name = "secondary_table_embedded_details")
	public static class SecondaryTableEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		@AttributeOverride(name = "line1", column = @Column(name = "street", table = "secondary_table_embedded_details"))
		@AttributeOverride(name = "zipCode", column = @Column(name = "postal_code", table = "secondary_table_embedded_details"))
		private Address address;
	}

	@Entity(name = "EmbeddedTableEntity")
	@Table(name = "embedded_table_entities")
	@SecondaryTable(name = "embedded_table_entity_details")
	public static class EmbeddedTableEntity {
		@Id
		private Integer id;
		@Embedded
		@EmbeddedTable("embedded_table_entity_details")
		private Address address;
	}

	@Entity(name = "NestedEmbeddedEntity")
	@Table(name = "nested_embedded")
	public static class NestedEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		private AddressWithLocation address;
	}

	@Entity(name = "NestedOverrideEmbeddedEntity")
	@Table(name = "nested_override_embedded")
	public static class NestedOverrideEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		@AttributeOverride(name = "location.city", column = @Column(name = "home_city"))
		@AttributeOverride(name = "location.country", column = @Column(name = "home_country"))
		private AddressWithLocation address;
	}

	@Entity(name = "NestedConvertEmbeddedEntity")
	@Table(name = "nested_convert_embedded")
	public static class NestedConvertEmbeddedEntity {
		@Id
		private Integer id;
		@Embedded
		@Convert(attributeName = "location.city", converter = CityConverter.class)
		private AddressWithConvertedLocation address;
	}

	@Entity(name = "EmbeddedAssociationEntity")
	@Table(name = "embedded_association")
	public static class EmbeddedAssociationEntity {
		@Id
		private Integer id;
		@Embedded
		private AddressWithCountry address;
	}

	@Entity(name = "NestedAssociationOverrideEntity")
	@Table(name = "nested_association_override")
	public static class NestedAssociationOverrideEntity {
		@Id
		private Integer id;
		@Embedded
		@AssociationOverride(name = "location.country", joinColumns = @JoinColumn(name = "home_country_id"))
		private AddressWithAssociationLocation address;
	}

	@Entity(name = "NestedCompositeAssociationOverrideEntity")
	@Table(name = "nested_composite_association_override")
	public static class NestedCompositeAssociationOverrideEntity {
		@Id
		private Integer id;
		@Embedded
		@AssociationOverride(name = "location.country", joinColumns = {
				@JoinColumn(name = "home_country_region", referencedColumnName = "region"),
				@JoinColumn(name = "home_country_code", referencedColumnName = "code")
		})
		private AddressWithCompositeAssociationLocation address;
	}

	@Entity(name = "AssociationOverrideJoinTableEntity")
	@Table(name = "association_override_join_table")
	public static class AssociationOverrideJoinTableEntity {
		@Id
		private Integer id;
		@Embedded
		@AssociationOverride(name = "country", joinTable = @JoinTable(
				name = "embedded_country_links",
				joinColumns = @JoinColumn(name = "owner_id", referencedColumnName = "id"),
				inverseJoinColumns = @JoinColumn(name = "country_id", referencedColumnName = "id")
		))
		private AddressWithCountry address;
	}

	@Entity(name = "NestedAssociationOverrideJoinTableEntity")
	@Table(name = "nested_association_override_join_table")
	public static class NestedAssociationOverrideJoinTableEntity {
		@Id
		private Integer id;
		@Embedded
		@AssociationOverride(name = "location.country", joinTable = @JoinTable(
				name = "nested_embedded_country_links",
				joinColumns = @JoinColumn(name = "owner_id", referencedColumnName = "id"),
				inverseJoinColumns = @JoinColumn(name = "country_id", referencedColumnName = "id")
		))
		private AddressWithAssociationLocation address;
	}

	@Entity(name = "NestedCompositeAssociationOverrideJoinTableEntity")
	@Table(name = "nested_composite_association_override_join_table")
	public static class NestedCompositeAssociationOverrideJoinTableEntity {
		@Id
		private Integer id;
		@Embedded
		@AssociationOverride(name = "location.country", joinTable = @JoinTable(
				name = "nested_embedded_composite_country_links",
				joinColumns = @JoinColumn(name = "owner_id", referencedColumnName = "id"),
				inverseJoinColumns = {
						@JoinColumn(name = "country_region", referencedColumnName = "region"),
						@JoinColumn(name = "country_code", referencedColumnName = "code")
				}
		))
		private AddressWithCompositeAssociationLocation address;
	}

	@Entity(name = "ComponentFactsEntity")
	@Table(name = "component_facts")
	public static class ComponentFactsEntity {
		@Id
		private Integer id;
		@Embedded
		@AttributeOverride(name = "city", column = @Column(name = "home_city"))
		@AssociationOverride(name = "country", joinColumns = @JoinColumn(name = "country_fk"))
		private ComponentFacts facts;
	}

	@Entity(name = "GenericAmountEntity")
	@Table(name = "generic_amount_entities")
	public static class GenericAmountEntity {
		@Id
		private Integer id;
		@Embedded
		private GenericAmount price;
	}

	@Entity(name = "ComponentPluralOwner")
	@Table(name = "component_plural_owners")
	public static class ComponentPluralOwner {
		@Id
		private Integer id;
		@Embedded
		private ComponentPluralFacts facts;
	}

	@Entity(name = "ComponentPluralChild")
	@Table(name = "component_plural_children")
	public static class ComponentPluralChild {
		@Id
		private Integer id;
	}

	@Entity(name = "ComponentPluralTag")
	@Table(name = "component_plural_tags")
	public static class ComponentPluralTag {
		@Id
		private Integer id;
	}

	@Entity(name = "NestedComponentPluralOwner")
	@Table(name = "nested_component_plural_owners")
	public static class NestedComponentPluralOwner {
		@Id
		private Integer id;
		@Embedded
		private NestedComponentPluralFacts facts;
	}

	@Entity(name = "Country")
	@Table(name = "countries")
	public static class Country {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "CompositeCountry")
	@Table(name = "composite_countries")
	public static class CompositeCountry {
		@EmbeddedId
		private CompositeCountryPk id;
		private String name;
	}

	@Embeddable
	public static class Address {
		private String line1;
		private String zipCode;
	}

	@Embeddable
	public static class AddressWithLocation {
		private String line1;
		private String zipCode;
		private Location location;
	}

	@Embeddable
	public static class Location {
		private String city;
		private String country;
	}

	@Embeddable
	public static class AddressWithConvertedLocation {
		private String line1;
		private String zipCode;
		private ConvertedLocation location;
	}

	@Embeddable
	public static class ConvertedLocation {
		private String city;
		@Convert(converter = CountryConverter.class)
		private String country;
	}

	@Embeddable
	public static class AddressWithCountry {
		private String line1;
		@jakarta.persistence.ManyToOne
		private Country country;
	}

	@Embeddable
	public static class AddressWithAssociationLocation {
		private String line1;
		private AssociationLocation location;
	}

	@Embeddable
	public static class AssociationLocation {
		private String city;
		@jakarta.persistence.ManyToOne
		private Country country;
	}

	@Embeddable
	public static class AddressWithCompositeAssociationLocation {
		private String line1;
		private CompositeAssociationLocation location;
	}

	@Embeddable
	public static class CompositeAssociationLocation {
		private String city;
		@jakarta.persistence.ManyToOne
		private CompositeCountry country;
	}

	@Embeddable
	public static class CompositeCountryPk {
		private String code;
		private String region;
	}

	@Embeddable
	public static class ComponentFacts {
		private String city;
		@Convert(converter = CountryConverter.class)
		private String code;
		@Formula("upper(city)")
		private String cityFormula;
		@Collate("ucs_basic")
		private String collated;
		@jakarta.persistence.ManyToOne
		private Country country;
	}

	@Embeddable
	public static class ComponentPluralFacts {
		@ElementCollection
		private java.util.List<String> labels;
		@ElementCollection
		private java.util.List<ComponentPluralPart> parts;
		@OneToMany
		private java.util.List<ComponentPluralChild> children;
		@ManyToMany
		private java.util.Set<ComponentPluralTag> tags;
	}

	@Embeddable
	public static class ComponentPluralPart {
		private String name;
	}

	@Embeddable
	public static class NestedComponentPluralFacts {
		private NestedComponentPluralDetails details;
	}

	@Embeddable
	public static class NestedComponentPluralDetails {
		@ElementCollection
		private java.util.List<String> labels;
	}

	@Entity(name = "EmbeddedIdentifierWithPluralEntity")
	@Table(name = "embedded_identifier_with_plural")
	public static class EmbeddedIdentifierWithPluralEntity {
		@EmbeddedId
		private EmbeddedIdentifierWithPlural id;
	}

	@Embeddable
	public static class EmbeddedIdentifierWithPlural {
		private Integer id;
		@ElementCollection
		private java.util.List<String> labels;
	}

	@Entity(name = "EmbeddedIdentifierWithUnannotatedPluralEntity")
	@Table(name = "embedded_identifier_with_unannotated_plural")
	public static class EmbeddedIdentifierWithUnannotatedPluralEntity {
		@EmbeddedId
		private EmbeddedIdentifierWithUnannotatedPlural id;
	}

	@Embeddable
	public static class EmbeddedIdentifierWithUnannotatedPlural {
		private Integer id;
		private java.util.List<String> labels;
	}

	@Entity(name = "EmbeddedIdentifierWithNestedPluralEntity")
	@Table(name = "embedded_identifier_with_nested_plural")
	public static class EmbeddedIdentifierWithNestedPluralEntity {
		@EmbeddedId
		private EmbeddedIdentifierWithNestedPlural id;
	}

	@Embeddable
	public static class EmbeddedIdentifierWithNestedPlural {
		private Integer id;
		private NestedPluralIdentifierPart nested;
	}

	@Embeddable
	public static class NestedPluralIdentifierPart {
		private String code;
		@ElementCollection
		private java.util.List<String> labels;
	}

	@Entity(name = "EmbeddedIdentifierWithJoinTableAssociationEntity")
	@Table(name = "embedded_identifier_join_table_association")
	public static class EmbeddedIdentifierWithJoinTableAssociationEntity {
		@EmbeddedId
		private EmbeddedIdentifierWithJoinTableAssociation id;
	}

	@Embeddable
	public static class EmbeddedIdentifierWithJoinTableAssociation {
		@jakarta.persistence.ManyToOne
		@JoinTable(
				name = "embedded_id_country_links",
				joinColumns = @JoinColumn(name = "owner_country_id", referencedColumnName = "country_id"),
				inverseJoinColumns = @JoinColumn(name = "country_id", referencedColumnName = "id")
		)
		private Country country;
	}

	@Entity(name = "EmbeddedIdentifierInverseOneToOneOwner")
	@Table(name = "embedded_identifier_inverse_one_to_one_owner")
	public static class EmbeddedIdentifierInverseOneToOneOwner {
		@Id
		private Integer id;
		@jakarta.persistence.OneToOne
		@JoinColumn(name = "dependent_id")
		private EmbeddedIdentifierWithInverseOneToOneEntity dependent;
	}

	@Entity(name = "EmbeddedIdentifierWithInverseOneToOneEntity")
	@Table(name = "embedded_identifier_inverse_one_to_one")
	public static class EmbeddedIdentifierWithInverseOneToOneEntity {
		@EmbeddedId
		private EmbeddedIdentifierWithInverseOneToOne id;
	}

	@Embeddable
	public static class EmbeddedIdentifierWithInverseOneToOne {
		@jakarta.persistence.OneToOne(mappedBy = "dependent")
		private EmbeddedIdentifierInverseOneToOneOwner owner;
	}

	@MappedSuperclass
	public static class GenericAmountBase<T extends Number> {
		private T amount;
	}

	@Embeddable
	public static class GenericAmount extends GenericAmountBase<java.math.BigDecimal> {
	}

	@Embeddable
	@DiscriminatorColumn(name = "polymorphic_value_type")
	public static class PolymorphicValue {
		private String baseValue;
	}

	@Embeddable
	public static class FirstPolymorphicValue extends PolymorphicValue {
		private String firstValue;
	}

	@Embeddable
	public static class SecondPolymorphicValue extends PolymorphicValue {
		private String secondValue;
	}

	@Entity
	public static class PolymorphicEmbeddableEntity {
		@Id
		private Integer id;

		@Embedded
		private PolymorphicValue value;
	}

	@MappedSuperclass
	public static class GenericPolymorphicBase<T extends Number> {
		private T amount;
	}

	@Embeddable
	@DiscriminatorColumn(name = "generic_polymorphic_type")
	public static class GenericPolymorphicValue extends GenericPolymorphicBase<java.math.BigDecimal> {
		private String baseValue;
	}

	@Embeddable
	public static class GenericPolymorphicSubtype extends GenericPolymorphicValue {
		private String subtypeValue;
	}

	@Entity
	public static class GenericPolymorphicEmbeddableEntity {
		@Id
		private Integer id;

		@Embedded
		private GenericPolymorphicValue value;
	}

	@Embeddable
	public static class NestedPolymorphicContainer {
		@Embedded
		private NestedPolymorphicValue nested;
	}

	@Embeddable
	@DiscriminatorColumn(name = "nested_polymorphic_type")
	public static class NestedPolymorphicValue {
		private String nestedBaseValue;
	}

	@Embeddable
	public static class NestedPolymorphicSubtype extends NestedPolymorphicValue {
		private String nestedSubtypeValue;
	}

	@Entity
	public static class NestedPolymorphicEntity {
		@Id
		private Integer id;

		@Embedded
		private NestedPolymorphicContainer container;
	}

	public static class CityConverter implements AttributeConverter<String, String> {
		@Override
		public String convertToDatabaseColumn(String attribute) {
			return attribute;
		}

		@Override
		public String convertToEntityAttribute(String dbData) {
			return dbData;
		}
	}

	public static class CountryConverter implements AttributeConverter<String, String> {
		@Override
		public String convertToDatabaseColumn(String attribute) {
			return attribute;
		}

		@Override
		public String convertToEntityAttribute(String dbData) {
			return dbData;
		}
	}
}

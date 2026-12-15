package org.hibernate.orm.test.intg;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import org.hibernate.boot.models.HibernateAnnotations;
import org.hibernate.boot.model.relational.PhysicalNamespaceName;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.boot.models.JpaAnnotations;
import org.hibernate.boot.models.annotations.internal.EntityJpaAnnotation;
import org.hibernate.boot.models.internal.ModelsHelper;
import org.hibernate.boot.spi.AdditionalMappingContributions;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.boot.spi.ProcessedEntity;
import org.hibernate.boot.spi.ProcessedMappings;
import org.hibernate.boot.spi.AdditionalMappingContributorContext;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.models.Creator;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.ClassDetailsRegistry;
import org.hibernate.models.spi.MutableClassDetails;
import org.hibernate.models.spi.MutableMemberDetails;
import org.hibernate.models.spi.ModelsContext;
import org.hibernate.models.spi.TypeDetails;

import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry.JavaService;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author Steve Ebersole
 * @implNote hibernate-envers is already a full testing of contributing a {@code hbm.xml}
 * document; so we skip that here until if/when we transition it to use a better approach
 */
public class AdditionalMappingContributorTests {

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = AdditionalMappingContributor.class,
					impl = AdditionalMappingContributorTests.ClassContributorImpl.class
			)
	)
	@DomainModel( annotatedClasses = Entity1.class )
	@SessionFactory
	@SuppressWarnings("JUnitMalformedDeclaration")
	void verifyClassContribution(DomainModelScope domainModelScope, SessionFactoryScope sessionFactoryScope) {
		final PersistentClass binding = domainModelScope.getDomainModel().getEntityBinding( Entity2.class.getName() );
		assertThat( binding ).isNotNull();
		assertThat( binding.getIdentifierProperty() ).isNotNull();
		assertThat( binding.getProperties() ).hasSize( 1 );

		sessionFactoryScope.inTransaction( (session) -> {
			//noinspection deprecation
			final List<?> results = session.createSelectionQuery( "from Entity2", Entity2.class ).list();
			assertThat( results ).hasSize( 0 );
		} );
	}

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = AdditionalMappingContributor.class,
					impl = AdditionalMappingContributorTests.OrmXmlContributorImpl.class
			)
	)
	@DomainModel
	@SessionFactory
	@SuppressWarnings("JUnitMalformedDeclaration")
	void verifyOrmXmlContribution(DomainModelScope domainModelScope, SessionFactoryScope sessionFactoryScope) {
		final PersistentClass binding = domainModelScope.getDomainModel().getEntityBinding( Entity3.class.getName() );
		assertThat( binding ).isNotNull();
		assertThat( binding.getIdentifierProperty() ).isNotNull();
		assertThat( binding.getProperties() ).hasSize( 1 );

		sessionFactoryScope.inTransaction( (session) -> {
			//noinspection deprecation
			final List<?> results = session.createSelectionQuery( "from Entity3", Entity3.class ).list();
			assertThat( results ).hasSize( 0 );
		} );
	}

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = AdditionalMappingContributor.class,
					impl = AdditionalMappingContributorTests.JdkClassDetailsContributorImpl.class
			)
	)
	@DomainModel
	@SessionFactory
	@SuppressWarnings("JUnitMalformedDeclaration")
	void verifyJdkClassDetailsContributions(
			DomainModelScope domainModelScope,
			SessionFactoryScope sessionFactoryScope) {
		final PersistentClass entity4Binding = domainModelScope.getDomainModel()
				.getEntityBinding( Entity4.class.getName() );
		assertThat( entity4Binding ).isNotNull();
		assertThat( entity4Binding.getIdentifierProperty() ).isNotNull();
		assertThat( entity4Binding.getProperties() ).hasSize( 1 );

		final PersistentClass entity5Binding = domainModelScope.getDomainModel()
				.getEntityBinding( Entity5.class.getName() );
		assertThat( entity5Binding ).isNotNull();
		assertThat( entity5Binding.getIdentifierProperty() ).isNotNull();
		assertThat( entity5Binding.getProperties() ).hasSize( 1 );

		sessionFactoryScope.inTransaction( (session) -> {
			//noinspection deprecation
			final List<?> results4 = session.createSelectionQuery( "from Entity4", Entity4.class ).list();
			assertThat( results4 ).hasSize( 0 );

			//noinspection deprecation
			final List<?> results5 = session.createSelectionQuery( "from ___Entity5___", Entity5.class ).list();
			assertThat( results5 ).hasSize( 0 );
		} );
	}

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = AdditionalMappingContributor.class,
					impl = AdditionalMappingContributorTests.DynamicClassDetailsContributorImpl.class
			)
	)
	@DomainModel
	@SessionFactory
	@SuppressWarnings("JUnitMalformedDeclaration")
	void verifyDynamicClassDetailsContributions(
			DomainModelScope domainModelScope,
			SessionFactoryScope sessionFactoryScope) {
		final PersistentClass entity6Binding = domainModelScope.getDomainModel().getEntityBinding( "Entity6" );
		assertThat( entity6Binding ).isNotNull();
		assertThat( entity6Binding.getIdentifierProperty() ).isNotNull();
		assertThat( entity6Binding.getProperties() ).hasSize( 1 );

		sessionFactoryScope.inTransaction( (session) -> {
			//noinspection deprecation
			final List<?> results6 = session.createSelectionQuery( "from Entity6", Map.class ).list();
			assertThat( results6 ).hasSize( 0 );
		} );
	}

	@Test
	@BootstrapServiceRegistry(
			javaServices = @JavaService(
					role = AdditionalMappingContributor.class,
					impl = AdditionalMappingContributorTests.ClassEmptyXmlMapsContributorImpl.class
			)
	)
	@DomainModel
	@SessionFactory
	@SuppressWarnings("JUnitMalformedDeclaration")
	void verifyEntityAndOrmXmlContribution(DomainModelScope domainModelScope, SessionFactoryScope sessionFactoryScope) {
		final PersistentClass binding = domainModelScope.getDomainModel().getEntityBinding( Entity6.class.getName() );
		assertThat( binding ).isNotNull();
		assertThat( binding.getIdentifierProperty() ).isNotNull();
		assertThat( binding.getProperties() ).hasSize( 1 );

		sessionFactoryScope.inTransaction( (session) -> {
			//noinspection deprecation
			final List<?> results = session.createSelectionQuery( "from Entity6", Entity6.class ).list();
			assertThat( results ).hasSize( 0 );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@BootstrapServiceRegistry(javaServices = @JavaService(role = AdditionalMappingContributor.class, impl = LateNamespaceXmlContributor.class))
	@DomainModel(annotatedClasses = Entity1.class)
	void lateXmlDefaultsDoNotReinitializeImplicitNamespace(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		assertThat( metadata.getDatabase().getPhysicalImplicitNamespaceName() ).isSameAs( LateNamespaceXmlContributor.before );
		assertThat( metadata.getEntityBinding( LateQualifiedEntity.class.getName() ).getTable().getSchema() )
				.isEqualTo( "document_scope" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	@BootstrapServiceRegistry(javaServices = @JavaService(role = AdditionalMappingContributor.class, impl = ExplicitNamespaceContributor.class))
	@DomainModel(annotatedClasses = Entity1.class)
	void contributorMayExplicitlyAdjustImplicitNamespace(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		assertThat( metadata.getDatabase().getPhysicalImplicitNamespaceName() ).isSameAs( ExplicitNamespaceContributor.adjusted );
		assertThat( metadata.getDatabase().getPhysicalImplicitNamespaceName().schema().getText() ).isEqualTo( "contributor_scope" );
	}

	@Entity(name = "LateQualifiedEntity")
	public static class LateQualifiedEntity {
		@Id
		Long id;
	}

	public static class LateNamespaceXmlContributor implements AdditionalMappingContributor {
		static PhysicalNamespaceName before;

		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext context
		) {
			before = contributions.getDatabase().getPhysicalImplicitNamespaceName();
			try ( var stream = context.getResourceStreamLocator().locateResourceStream( "mappings/intg/contributed-namespace-defaults.xml" ) ) {
				contributions.contributeBinding( stream );
			}
			catch (IOException e) {
				throw new IllegalStateException( e );
			}
		}
	}

	public static class ExplicitNamespaceContributor implements AdditionalMappingContributor {
		static PhysicalNamespaceName adjusted;

		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext context
		) {
			contributions.getDatabase().adjustDefaultNamespace( null, new LogicalName( "contributor_scope", false, true ) );
			adjusted = contributions.getDatabase().getPhysicalImplicitNamespaceName();
			contributions.contributeEntity( LateQualifiedEntity.class );
		}
	}

	@Entity(name = "Entity1")
	@Table(name = "Entity1")
	public static class Entity1 {
		@Id
		private Integer id;
		@Basic
		private String name;

		@SuppressWarnings("unused")
		protected Entity1() {
			// for use by Hibernate
		}

		public Entity1(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}


	@Entity(name = "Entity2")
	@Table(name = "Entity2")
	public static class Entity2 {
		@Id
		private Integer id;
		@Basic
		private String name;

		@SuppressWarnings("unused")
		protected Entity2() {
			// for use by Hibernate
		}

		public Entity2(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Entity3")
	@Table(name = "Entity3")
	public static class Entity3 {
		@Id
		private Integer id;
		@Basic
		private String name;

		@SuppressWarnings("unused")
		protected Entity3() {
			// for use by Hibernate
		}

		public Entity3(Integer id, String name) {
			this.id = id;
			this.name = name;
		}

		public Integer getId() {
			return id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@SuppressWarnings("unused")
	@Entity(name = "Entity4")
	@Table(name = "Entity4")
	public static class Entity4 {
		@Id
		private Integer id;
		private String name;
	}

	@SuppressWarnings("unused")
	@Table(name = "Entity5")
	public static class Entity5 {
		private Integer id;
		private String name;
	}

	@SuppressWarnings("unused")
	public static class Entity6 {
		private Integer id;
		private String name;
	}

	public static class ClassContributorImpl implements AdditionalMappingContributor {
		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext contributorContext) {
			assertThat( processedMappings.getMappedEntityNames() )
					.containsExactly( Entity1.class.getName() );
			final ProcessedEntity entity1 = processedMappings.getEntityBinding( Entity1.class.getName() );
			assertThat( entity1 ).isNotNull();
			assertThat( entity1.getEntityName() ).isEqualTo( Entity1.class.getName() );
			assertThat( entity1.getJpaEntityName() ).isEqualTo( "Entity1" );
			assertThat( entity1.getClassName() ).isEqualTo( Entity1.class.getName() );
			assertThat( entity1.isHierarchyRoot() ).isTrue();
			assertThat( entity1.getSuperEntityName() ).isNull();
			assertThat( entity1.getDeclaredAttributeNames() ).containsExactlyInAnyOrder( "id", "name" );
			contributions.contributeEntity( Entity2.class );
		}
	}

	public static class OrmXmlContributorImpl implements AdditionalMappingContributor {
		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext contributorContext) {
			try (final InputStream stream = contributorContext.getResourceStreamLocator().locateResourceStream(
					"mappings/intg/contributed-mapping.xml" )) {
				contributions.contributeBinding( stream );
			}
			catch (IOException e) {
				throw new RuntimeException( e );
			}
		}
	}

	public static class JdkClassDetailsContributorImpl implements AdditionalMappingContributor {
		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext contributorContext) {
			final ModelsContext modelsContext = contributorContext.getModelsContext();
			final ClassDetailsRegistry classDetailsRegistry = modelsContext.getClassDetailsRegistry();

			contributeEntity4Details( contributions, modelsContext, classDetailsRegistry );
			contributeEntity5Details( contributions, modelsContext, classDetailsRegistry );
		}

		private static void contributeEntity4Details(
				AdditionalMappingContributions contributions,
				ModelsContext ModelsContext,
				ClassDetailsRegistry classDetailsRegistry) {
			final ClassDetails entity4Details = ModelsHelper.resolveClassDetails(
					Entity4.class.getName(),
					classDetailsRegistry,
					() -> Creator.createJdkClassDetails( Entity4.class, ModelsContext )
			);
			contributions.contributeManagedClass( entity4Details );
		}

		private static void contributeEntity5Details(
				AdditionalMappingContributions contributions,
				ModelsContext modelBuildingContext,
				ClassDetailsRegistry classDetailsRegistry) {
			final ClassDetails entity5Details = ModelsHelper.resolveClassDetails(
					Entity5.class.getName(),
					classDetailsRegistry,
					() -> {
						final MutableClassDetails jdkClassDetails = Creator.createJdkClassDetails(
								Entity5.class,
								modelBuildingContext
						);

						final EntityJpaAnnotation entityUsage = (EntityJpaAnnotation) jdkClassDetails.applyAnnotationUsage(
								JpaAnnotations.ENTITY,
								modelBuildingContext
						);
						entityUsage.name( "___Entity5___" );

						final MutableMemberDetails idField = (MutableMemberDetails) jdkClassDetails.findFieldByName(
								"id" );
						idField.applyAnnotationUsage( JpaAnnotations.ID, modelBuildingContext );

						return jdkClassDetails;
					}
			);
			contributions.contributeManagedClass( entity5Details );
		}
	}

	public static class DynamicClassDetailsContributorImpl implements AdditionalMappingContributor {
		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext contributorContext) {
			final ModelsContext modelsContext = contributorContext.getModelsContext();
			final ClassDetailsRegistry classDetailsRegistry = modelsContext.getClassDetailsRegistry();
			contributeEntity6Details( contributions, modelsContext, classDetailsRegistry );
		}

		private void contributeEntity6Details(
				AdditionalMappingContributions contributions,
				ModelsContext modelBuildingContext,
				ClassDetailsRegistry classDetailsRegistry) {
			final ClassDetails entity6Details = ModelsHelper.resolveClassDetails(
					"Entity6",
					classDetailsRegistry,
					() -> {
						final MutableClassDetails classDetails = Creator.createDynamicClassDetails(
								"Entity6",
								modelBuildingContext
						);
						final EntityJpaAnnotation entityUsage = (EntityJpaAnnotation) classDetails.applyAnnotationUsage(
								JpaAnnotations.ENTITY,
								modelBuildingContext
						);
						entityUsage.name( "Entity6" );

						final MutableMemberDetails idMember = Creator.createDynamicMemberDetails(
								"id",
								TypeDetails.classType( classDetailsRegistry.resolveClassDetails( Integer.class.getName() ) ),
								classDetails,
								false,
								false,
								modelBuildingContext
						);
						classDetails.addField( idMember.asFieldDetails() );
						idMember.applyAnnotationUsage( JpaAnnotations.ID, modelBuildingContext );

						final MutableMemberDetails nameMember = Creator.createDynamicMemberDetails(
								"name",
								TypeDetails.classType( classDetailsRegistry.resolveClassDetails( String.class.getName() ) ),
								classDetails,
								false,
								false,
								modelBuildingContext
						);
						classDetails.addField( nameMember.asFieldDetails() );
						nameMember.applyAnnotationUsage( HibernateAnnotations.NATIONALIZED, modelBuildingContext );

						return classDetails;
					}
			);
			contributions.contributeManagedClass( entity6Details );
		}
	}

	public static class ClassEmptyXmlMapsContributorImpl implements AdditionalMappingContributor {

		@Override
		public String getContributorName() {
			return "some-custom-contributor";
		}

		@Override
		public void contribute(
				AdditionalMappingContributions contributions,
				ProcessedMappings processedMappings,
				AdditionalMappingContributorContext contributorContext) {
			contributions.contributeEntity( Entity6.class );
			try (final InputStream stream = contributorContext.getResourceStreamLocator().locateResourceStream(
					"mappings/intg/contributed-mapping-another.xml" )) {
				contributions.contributeBinding( stream );
			}
			catch (IOException e) {
				throw new RuntimeException( e );
			}

		}
	}
}

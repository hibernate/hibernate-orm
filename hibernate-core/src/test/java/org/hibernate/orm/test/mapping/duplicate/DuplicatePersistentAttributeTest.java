package org.hibernate.orm.test.mapping.duplicate;

import jakarta.annotation.Nullable;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.hibernate.annotations.ValueGenerationType;
import org.hibernate.generator.internal.CurrentTimestampGeneration;
import org.hibernate.orm.test.mapping.duplicate.other.PackagePrivateAccessorBase;
import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import org.hibernate.AnnotationException;
import org.hibernate.annotations.Nationalized;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/// A managed type may not declare or inherit two persistent attributes with
/// the same name. A property accessor which overrides the accessor of an
/// inherited persistent property is the same attribute.
///
/// @author Steve Ebersole
@ServiceRegistry
public class DuplicatePersistentAttributeTest {

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// rejected

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredFromMappedSuperclass(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", FieldBase.class, FieldEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredFromSuperEntity(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", FieldRoot.class, FieldSub.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredTwoLevelsDown(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", FieldBase.class, FieldGrandchild.class, FieldMiddle.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredWithDifferentType(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", FieldBase.class, DifferentTypeEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void versionRedeclared(ServiceRegistryScope scope) {
		assertDuplicate( scope, "version", VersionedBase.class, VersionedEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void associationRedeclared(ServiceRegistryScope scope) {
		assertDuplicate( scope, "other", AssociationBase.class, AssociationEntity.class, FieldRoot.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldRedeclaredAsProperty(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", FieldBase.class, PropertyOverFieldEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void propertyRedeclaredAsField(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", PropertyBase.class, FieldOverPropertyEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void differentlyNamedAccessors(ServiceRegistryScope scope) {
		assertDuplicate( scope, "active", IsActiveBase.class, GetActiveEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldAndPropertyOfOneClassBothExplicit(ServiceRegistryScope scope) {
		final var sources = new MappingSources().addManagedClass( BothExplicitEntity.class );
		final String message = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		).getMessage();
		assertThat( message ).contains( "named 'name'" );
		assertThat( message ).contains( BothExplicitEntity.class.getName() + ".name'" );
		assertThat( message ).contains( BothExplicitEntity.class.getName() + ".getName'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void persistentPropertyOverriddenAsTransient(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Transient", PropertyBase.class, TransientOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithColumn(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Column", PropertyBase.class, ColumnOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithGenerator(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "GeneratedValue", PropertyBase.class, GeneratorOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithHibernateAnnotation(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Nationalized", PropertyBase.class, NationalizedOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithAccess(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Access", PropertyBase.class, AccessOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void idRedeclared(ServiceRegistryScope scope) {
		assertDuplicate( scope, "id", FieldBase.class, IdRedeclaringEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void privateAccessorIsNotOverridden(ServiceRegistryScope scope) {
		assertDuplicate( scope, "secret", PrivateAccessorBase.class, PrivateAccessorEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void packagePrivateAccessorIsNotOverriddenAcrossPackages(ServiceRegistryScope scope) {
		assertDuplicate( scope, "name", PackagePrivateAccessorBase.class, OtherPackageEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithMetaAnnotatedAnnotation(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Stamped", PropertyBase.class, MetaAnnotatedOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorRepeatingInheritedAnnotation(ServiceRegistryScope scope) {
		assertOverrideRejected( scope, "Id", PropertyBase.class, RepeatedIdOverrideEntity.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorMappedInXml(ServiceRegistryScope scope) {
		final var sources = new MappingSources()
				.addManagedClasses( PropertyBase.class, XmlOverrideEntity.class )
				.addMappingResource( "mappings/duplicate/annotated-override.xml" );
		final String message = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		).getMessage();
		assertThat( message ).contains( "'" + XmlOverrideEntity.class.getName() + ".getName'" );
		assertThat( message ).contains( "'" + PropertyBase.class.getName() + ".getName'" );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// accepted

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void propertyOverridden(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, PropertyEntity.class, PropertyBase.class );
		assertThat( entity.getProperties().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void propertyOverriddenWithBackingField(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, BackingFieldEntity.class, PropertyBase.class );
		assertThat( entity.getProperties().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void propertyOverriddenInSubEntity(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, PropertySub.class, PropertyRoot.class );
		assertThat( entity.getPropertyClosure().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithUnrelatedAnnotations(ServiceRegistryScope scope) {
		assertBoots( scope, ValidatedOverrideEntity.class, PropertyBase.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void transientFieldHidesInheritedField(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, TransientHidingEntity.class, FieldBase.class );
		assertThat( entity.getProperties().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void fieldHidesNonManagedSuperclassField(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, PlainBaseEntity.class );
		assertThat( entity.getProperties().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void transientAncestorAccessorMappedBySubtype(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, MappedBySubtypeEntity.class, TransientAccessorBase.class );
		assertThat( entity.getProperty( "name" ).getValue().getColumns().get( 0 ).getName() )
				.isEqualTo( "sub_name" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void interfaceAccessorMappedByEntity(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, NamedEntity.class );
		assertThat( entity.getProperty( "name" ).getValue().getColumns().get( 0 ).getName() )
				.isEqualTo( "the_name" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void explicitPropertyOverImplicitFieldOfOneClass(ServiceRegistryScope scope) {
		final var entity = assertBoots( scope, OneExplicitEntity.class );
		assertThat( entity.getProperties().size() ).isEqualTo( 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void siblingSubclasses(ServiceRegistryScope scope) {
		assertBoots( scope, SiblingOne.class, SiblingRoot.class, SiblingTwo.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	void overridingAccessorWithNullabilityAnnotation(ServiceRegistryScope scope) {
		assertBoots( scope, NullableOverrideEntity.class, PropertyBase.class );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// support

	private static org.hibernate.mapping.PersistentClass assertBoots(
			ServiceRegistryScope scope,
			Class<?> entity,
			Class<?>... others) {
		final var sources = new MappingSources()
				.addManagedClasses( others )
				.addManagedClass( entity );
		final var metadata = MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources );
		final var binding = metadata.getEntityBinding( entity.getName() );
		assertThat( binding ).isNotNull();
		return binding;
	}

	private static void assertDuplicate(
			ServiceRegistryScope scope,
			String attribute,
			Class<?> first,
			Class<?> second,
			Class<?>... others) {
		final String message = bootFailure( scope, first, second, others );
		assertThat( message ).contains( "'" + second.getName() + "'" );
		assertThat( message ).contains( "named '" + attribute + "'" );
		assertThat( message ).contains( "'" + first.getName() + "." );
		assertThat( message ).contains( "'" + second.getName() + "." );
	}

	private static void assertOverrideRejected(
			ServiceRegistryScope scope,
			String annotation,
			Class<?> overridden,
			Class<?> overriding) {
		final String message = bootFailure( scope, overridden, overriding );
		assertThat( message ).contains( "'" + overriding.getName() + "." );
		assertThat( message ).contains( "'" + overridden.getName() + "." );
		assertThat( message ).contains( "'@" + annotation + "'" );
	}

	private static String bootFailure(ServiceRegistryScope scope, Class<?> first, Class<?> second, Class<?>... others) {
		final var sources = new MappingSources()
				.addManagedClass( first )
				.addManagedClasses( others )
				.addManagedClass( second );
		return assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		).getMessage();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// field access models

	@MappedSuperclass
	public static class FieldBase {
		@Id
		protected Integer id;
		protected String name;

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "FieldEntity")
	public static class FieldEntity extends FieldBase {
		private String name;
	}

	@Entity(name = "DifferentTypeEntity")
	public static class DifferentTypeEntity extends FieldBase {
		private Integer name;
	}

	@MappedSuperclass
	public static class FieldMiddle extends FieldBase {
	}

	@Entity(name = "FieldGrandchild")
	public static class FieldGrandchild extends FieldMiddle {
		private String name;
	}

	@Entity(name = "TransientHidingEntity")
	public static class TransientHidingEntity extends FieldBase {
		@Transient
		private String name;
	}

	@Entity(name = "PropertyOverFieldEntity")
	public static class PropertyOverFieldEntity extends FieldBase {
		@Override
		@Access(AccessType.PROPERTY)
		public String getName() {
			return super.getName();
		}

		@Override
		public void setName(String name) {
			super.setName( name );
		}
	}

	@Entity(name = "FieldRoot")
	public static class FieldRoot {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "FieldSub")
	public static class FieldSub extends FieldRoot {
		private String name;
	}

	@MappedSuperclass
	public static class VersionedBase {
		@Id
		protected Integer id;
		@Version
		protected Integer version;
	}

	@Entity(name = "VersionedEntity")
	public static class VersionedEntity extends VersionedBase {
		private Integer version;
	}

	@MappedSuperclass
	public static class AssociationBase {
		@Id
		protected Integer id;
		@ManyToOne
		protected FieldRoot other;
	}

	@Entity(name = "AssociationEntity")
	public static class AssociationEntity extends AssociationBase {
		@ManyToOne
		private FieldRoot other;
	}

	@Entity(name = "BothExplicitEntity")
	public static class BothExplicitEntity {
		@Id
		private Integer id;
		@Access(AccessType.FIELD)
		private String name;

		@Access(AccessType.PROPERTY)
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "OneExplicitEntity")
	public static class OneExplicitEntity {
		@Id
		private Integer id;
		private String name;

		@Access(AccessType.PROPERTY)
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	public static class PlainBase {
		protected String name;
	}

	@Entity(name = "PlainBaseEntity")
	public static class PlainBaseEntity extends PlainBase {
		@Id
		private Integer id;
		private String name;
	}

	@Entity(name = "SiblingRoot")
	public static class SiblingRoot {
		@Id
		private Integer id;
	}

	@Entity(name = "SiblingOne")
	public static class SiblingOne extends SiblingRoot {
		@Column(name = "code_one")
		private String code;
	}

	@Entity(name = "SiblingTwo")
	public static class SiblingTwo extends SiblingRoot {
		@Column(name = "code_two")
		private String code;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// property access models

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class PropertyBase {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "PropertyEntity")
	@Access(AccessType.PROPERTY)
	public static class PropertyEntity extends PropertyBase {
		@Override
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "BackingFieldEntity")
	@Access(AccessType.PROPERTY)
	public static class BackingFieldEntity extends PropertyBase {
		private String name;

		@Override
		public String getName() {
			return name;
		}

		@Override
		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "ValidatedOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class ValidatedOverrideEntity extends PropertyBase {
		@Override
		@NotNull
		@Deprecated
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "FieldOverPropertyEntity")
	@Access(AccessType.FIELD)
	public static class FieldOverPropertyEntity extends PropertyBase {
		private String name;
	}

	@Entity(name = "TransientOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class TransientOverrideEntity extends PropertyBase {
		@Override
		@Transient
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "ColumnOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class ColumnOverrideEntity extends PropertyBase {
		@Override
		@Column(name = "other_name")
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "GeneratorOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class GeneratorOverrideEntity extends PropertyBase {
		@Override
		@GeneratedValue
		public Integer getId() {
			return super.getId();
		}
	}

	@Entity(name = "NationalizedOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class NationalizedOverrideEntity extends PropertyBase {
		@Override
		@Nationalized
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "AccessOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class AccessOverrideEntity extends PropertyBase {
		@Override
		@Access(AccessType.PROPERTY)
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "PropertyRoot")
	@Access(AccessType.PROPERTY)
	public static class PropertyRoot {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "PropertySub")
	@Access(AccessType.PROPERTY)
	public static class PropertySub extends PropertyRoot {
		@Override
		public String getName() {
			return super.getName();
		}
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class IsActiveBase {
		private Integer id;
		private boolean active;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public boolean isActive() {
			return active;
		}

		public void setActive(boolean active) {
			this.active = active;
		}
	}

	@Entity(name = "GetActiveEntity")
	@Access(AccessType.PROPERTY)
	public static class GetActiveEntity extends IsActiveBase {
		public boolean getActive() {
			return isActive();
		}
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class TransientAccessorBase {
		private Integer id;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Transient
		public String getName() {
			return null;
		}

		public void setName(String name) {
		}
	}

	@Entity(name = "MappedBySubtypeEntity")
	@Access(AccessType.PROPERTY)
	public static class MappedBySubtypeEntity extends TransientAccessorBase {
		private String name;

		@Override
		@Column(name = "sub_name")
		public String getName() {
			return name;
		}

		@Override
		public void setName(String name) {
			this.name = name;
		}
	}

	public interface Named {
		String getName();
	}

	@Entity(name = "NamedEntity")
	@Access(AccessType.PROPERTY)
	public static class NamedEntity implements Named {
		private Integer id;
		private String name;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		@Override
		@Column(name = "the_name")
		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// further models

	@Entity(name = "IdRedeclaringEntity")
	public static class IdRedeclaringEntity extends FieldBase {
		@Id
		private Integer id;
	}

	@MappedSuperclass
	@Access(AccessType.PROPERTY)
	public static class PrivateAccessorBase {
		private Integer id;
		private String secret;

		@Id
		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		private String getSecret() {
			return secret;
		}

		private void setSecret(String secret) {
			this.secret = secret;
		}
	}

	@Entity(name = "PrivateAccessorEntity")
	@Access(AccessType.PROPERTY)
	public static class PrivateAccessorEntity extends PrivateAccessorBase {
		private String secret;

		public String getSecret() {
			return secret;
		}

		public void setSecret(String secret) {
			this.secret = secret;
		}
	}

	@Entity(name = "OtherPackageEntity")
	@Access(AccessType.PROPERTY)
	public static class OtherPackageEntity extends PackagePrivateAccessorBase {
		private String name;

		String getName() {
			return name;
		}

		void setName(String name) {
			this.name = name;
		}
	}

	@ValueGenerationType(generatedBy = CurrentTimestampGeneration.class)
	@Retention(RetentionPolicy.RUNTIME)
	@Target({ElementType.FIELD, ElementType.METHOD})
	public @interface Stamped {
	}

	@Entity(name = "MetaAnnotatedOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class MetaAnnotatedOverrideEntity extends PropertyBase {
		@Override
		@Stamped
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "RepeatedIdOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class RepeatedIdOverrideEntity extends PropertyBase {
		@Override
		@Id
		public Integer getId() {
			return super.getId();
		}
	}

	@Entity(name = "XmlOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class XmlOverrideEntity extends PropertyBase {
		@Override
		public String getName() {
			return super.getName();
		}
	}

	@Entity(name = "NullableOverrideEntity")
	@Access(AccessType.PROPERTY)
	public static class NullableOverrideEntity extends PropertyBase {
		@Override
		@Nullable
		public String getName() {
			return super.getName();
		}
	}
}

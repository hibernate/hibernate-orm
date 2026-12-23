package org.hibernate.orm.test.mapping.generics;

import java.io.Serializable;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Basic;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.MappingException;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TypeBinderType;
import org.hibernate.annotations.TypeRegistration;
import org.hibernate.binder.EntityBindingContext;
import org.hibernate.binder.TypeBinder;
import org.hibernate.boot.model.convert.internal.ConverterDescriptors;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.type.CustomType;
import org.hibernate.type.internal.SharedGenericBasicType;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.usertype.DynamicParameterizedType;
import org.hibernate.usertype.UserTypeSupport;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.type.SqlTypes;

import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.junit.jupiter.api.Test;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Verifies deterministic common storage selection and explicit conflict diagnostics.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
class SharedGenericStorageSelectionTest {
	@Test
	void identicalConcreteRepresentationsCanSupplyMissingStorage() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry,
					UntypedRoot.class,
					FirstText.class,
					SecondText.class
			);
			final var canonical = (BasicValue) metadata.getEntityBinding( UntypedRoot.class.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( canonical.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( Object.class );
			assertThat( canonical.requireResolution().getJdbcType().isString() ).isTrue();
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				factory.inTransaction( session -> {
					final var first = new FirstText();
					first.id = 1L;
					first.payload = "first";
					session.persist( first );
					final var second = new SecondText();
					second.id = 2L;
					second.payload = "second";
					session.persist( second );
				} );
				factory.inTransaction( session -> {
					assertThat( session.createMutationQuery( "update UntypedSharedRoot e set e.payload = :value" )
							.setParameter( "value", "changed" ).executeUpdate() ).isEqualTo( 2 );
					assertThat( session.createSelectionQuery(
							"select upper(e.payload) from UntypedSharedRoot e order by e.id",
							String.class
					).getResultList() ).containsExactly( "CHANGED", "CHANGED" );
				} );
			}
		}
	}

	@Test
	void missingStorageNeedsAtLeastOneConcreteCandidate() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					UntypedRoot.class,
					AbstractUntyped.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "no concrete common relational mapping" );
		}
	}

	@Test
	void concreteErasedDeclarationCannotBorrowOnlyItsChildsCodec() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					ConcreteErasedRoot.class,
					ConcreteErasedText.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "no usable common relational mapping" );
		}
	}

	@Test
	void concreteErasedIntermediateIsAlsoAStorageCandidate() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					UntypedRoot.class,
					ConcreteErasedMiddle.class,
					ConcreteErasedLeaf.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "no usable common relational mapping" );
		}
	}

	@Test
	void jdbcDescriptorAloneStillNeedsAProvenCommonCodec() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry, BinaryRoot.class, BinaryText.class
			);
			final var canonical = (BasicValue) metadata.getEntityBinding( BinaryRoot.class.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( canonical.requireResolution().getJdbcMapping().convertToRelationalValue( "42" ) ).isEqualTo( "42" );
			assertThat( canonical.requireResolution().getJdbcType().isBinary() ).isTrue();
		}
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry, BinaryRoot.class, BinaryText.class, BinaryNumber.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "common relational mapping" );
		}
	}

	@Test
	void mappedSuperclassConflictIdentifiesDeclarationHierarchyAndApplication() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericInheritanceTest.Anchor.class,
					SharedGenericInheritanceTest.Between.class,
					SharedGenericInheritanceTest.BranchText.class,
					ConflictingBranchNumber.class
			) ).isInstanceOf( MappingException.class )
					.hasMessageContaining( SharedGenericInheritanceTest.Between.class.getName() + ".payload" )
					.hasMessageContaining( "hierarchy '" + SharedGenericInheritanceTest.Anchor.class.getName() + "'" )
					.hasMessageContaining( ConflictingBranchNumber.class.getName() );
		}
	}

	@Test
	void inferredCustomTypeRetainsItsRegisteredOrigin() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry,
					UntypedRoot.class,
					RegisteredFirstText.class,
					RegisteredSecondText.class
			);
			final var canonical = (BasicValue) metadata.getEntityBinding( UntypedRoot.class.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( canonical.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( Object.class );
			assertThat( canonical.requireResolution().getJdbcType().isString() ).isTrue();
			final var storage = ((SharedGenericBasicType<?>) canonical.requireResolution().getJdbcMapping()).getStorageMapping();
			assertThat( storage ).isInstanceOf( CustomType.class );
			assertThat( ((CustomType<?>) storage).getUserType() )
					.isInstanceOf( SharedGenericRelationalMappingTest.SqlStringType.class );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				factory.inTransaction( session -> {
					final var first = new RegisteredFirstText();
					first.id = 1L;
					first.payload = "registered";
					session.persist( first );
				} );
				factory.inTransaction( session -> assertThat( session.createSelectionQuery(
						"select e.payload from UntypedSharedRoot e", Object.class
				).getSingleResult() ).isEqualTo( "registered" ) );
			}
		}
	}

	@Test
	void registrationOriginDoesNotHideDifferentDynamicConfiguration() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericInheritanceTest.Anchor.class,
					ContextualBetween.class,
					ContextualFirst.class,
					ContextualSecond.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "common relational mapping" );
		}
	}

	@Test
	void identicalAutoAppliedConvertersSupplyOneCommonCodec() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadataWithAttributeConverters(
					registry,
					sources( UntypedRoot.class, FirstText.class, SecondText.class ),
					ConverterDescriptors.of( PrefixStringConverter.class )
			);
			final var canonical = (BasicValue) metadata.getEntityBinding( UntypedRoot.class.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( canonical.requireResolution().getJdbcMapping().convertToRelationalValue( "42" ) )
					.isEqualTo( "prefix:42" );
		}
	}

	@Test
	void subtypeRegistrationCannotReplaceTheDeclarationCodec() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericRelationalMappingTest.Root.class,
					RegisteredSerializableText.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "conflicting explicit relational mapping" );
		}
	}

	@Test
	void mappedSuperclassCannotAdoptItsOnlyConsumersRegistration() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericInheritanceTest.Anchor.class,
					SharedGenericInheritanceTest.Between.class,
					RegisteredBranchText.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "conflicting explicit relational mapping" );
		}
	}

	@Test
	void subtypeConverterStillTakesPrecedenceOverARegistration() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadataWithAttributeConverters(
					registry,
					sources( RegisteredCanonicalRoot.class, RegisteredCanonicalText.class ),
					ConverterDescriptors.of( PrefixStringConverter.class )
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "conflicting explicit relational mapping" );
		}
	}

	@Test
	void subtypeAutoAppliedConverterCannotSilentlyChangeCanonicalEncoding() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadataWithAttributeConverters(
					registry,
					sources(
							SharedGenericRelationalMappingTest.Root.class,
							SharedGenericRelationalMappingTest.Text.class,
							SharedGenericRelationalMappingTest.Number.class
					),
					ConverterDescriptors.of( PrefixStringConverter.class )
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "conflicting explicit relational mapping" );
		}
	}

	@Test
	void mixedConcreteRepresentationsDoNotChooseTheFirstSubtype() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					UntypedRoot.class,
					FirstText.class,
					UntypedNumber.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "common relational mapping" );
		}
	}

	@Test
	void converterImplementationMustAcceptEveryConcreteDomain() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					NarrowConverterRoot.class,
					NarrowText.class,
					NarrowNumber.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "canonical converter domain" );
		}
	}

	@Test
	void compatibleExplicitJdbcCodeKeepsTheCanonicalCodec() {
		// This positive case explicitly retains the root's Serializable codec.
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, "allow" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry, SharedGenericRelationalMappingTest.Root.class, CompatibleText.class
			);
			final var canonical = (BasicValue) metadata.getEntityBinding( SharedGenericRelationalMappingTest.Root.class.getName() )
					.getProperty( "payload" ).getValue();
			final var application = (BasicValue) metadata.getEntityBinding( CompatibleText.class.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( application.getRelationalDeclaration() ).isSameAs( canonical );
			assertThat( application.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( String.class );
			assertThat( application.requireResolution().getJdbcType() ).isSameAs( canonical.requireResolution().getJdbcType() );
		}
	}

	@Test
	void explicitSubtypeOverrideCannotReplaceCanonicalStorage() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericRelationalMappingTest.Root.class,
					SharedGenericRelationalMappingTest.Text.class,
					ConflictingNumber.class
			) ).isInstanceOf( MappingException.class ).hasMessageContaining( "conflicting explicit relational mapping" );
		}
	}

	private static MappingSources sources(Class<?>... types) {
		final var sources = new MappingSources();
		for ( var type : types ) {
			sources.addManagedClass( type );
		}
		return sources;
	}

	@Entity(name = "UntypedSharedRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class UntypedRoot<T> {
		@Id
		Long id;
		@Basic
		T payload;
	}

	@Entity(name = "UntypedFirstText")
	static class FirstText extends UntypedRoot<String> {
	}

	@Entity(name = "UntypedSecondText")
	static class SecondText extends UntypedRoot<String> {
	}

	@MappedSuperclass
	abstract static class ContextualBetween<T> extends SharedGenericInheritanceTest.Anchor {
		@Basic
		T payload;
	}

	@Entity(name = "ContextualRegisteredFirst")
	@TypeRegistration(basicClass = String.class, userType = ContextualStringType.class)
	static class ContextualFirst extends ContextualBetween<String> {
	}

	@Entity(name = "ContextualRegisteredSecond")
	static class ContextualSecond extends ContextualBetween<String> {
	}

	public static class ContextualStringType extends UserTypeSupport<String> implements DynamicParameterizedType {
		private String prefix;

		public ContextualStringType() {
			super( String.class, SqlTypes.VARCHAR );
		}

		@Override
		public void setParameterValues(Properties parameters) {
			prefix = ((ParameterType) parameters.get( PARAMETER_TYPE )).getTable() + ":";
		}

		@Override
		public String nullSafeGet(ResultSet rows, int position, WrapperOptions options) throws SQLException {
			final var value = rows.getString( position );
			if ( value != null && !value.startsWith( prefix ) ) {
				throw new IllegalArgumentException( "Unexpected table-specific encoding" );
			}
			return value == null ? null : value.substring( prefix.length() );
		}

		@Override
		public void nullSafeSet(
				PreparedStatement statement,
				String value,
				int position,
				WrapperOptions options
		) throws SQLException {
			statement.setString( position, value == null ? null : prefix + value );
		}
	}

	@Entity(name = "RegisteredSerializableText")
	@TypeRegistration(basicClass = String.class, userType = SharedGenericRelationalMappingTest.SqlStringType.class)
	static class RegisteredSerializableText extends SharedGenericRelationalMappingTest.Root<String> {
	}

	@Entity(name = "RegisteredBranchText")
	@TypeRegistration(basicClass = String.class, userType = SharedGenericRelationalMappingTest.SqlStringType.class)
	static class RegisteredBranchText extends SharedGenericInheritanceTest.Between<String> {
	}

	@Entity(name = "RegisteredCanonicalRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	@TypeRegistration(basicClass = Serializable.class, userType = SharedGenericRelationalMappingTest.PrefixedSerialType.class)
	abstract static class RegisteredCanonicalRoot<T extends Serializable> {
		@Id
		Long id;
		@Basic
		T payload;
	}

	@Entity(name = "RegisteredCanonicalText")
	static class RegisteredCanonicalText extends RegisteredCanonicalRoot<String> {
	}

	@Entity(name = "ConcreteErasedRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	static class ConcreteErasedRoot<T> {
		@Id
		Long id;
		@Basic
		T payload;
	}

	@Entity(name = "ConcreteErasedText")
	static class ConcreteErasedText extends ConcreteErasedRoot<String> {
	}

	@Entity(name = "ConcreteErasedMiddle")
	static class ConcreteErasedMiddle<T> extends UntypedRoot<T> {
	}

	@Entity(name = "ConcreteErasedLeaf")
	static class ConcreteErasedLeaf extends ConcreteErasedMiddle<String> {
	}

	@Entity(name = "BinarySharedRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class BinaryRoot<T> {
		@Id
		Long id;
		@Basic
		@JdbcTypeCode(SqlTypes.VARBINARY)
		T payload;
	}

	@Entity(name = "BinarySharedText")
	static class BinaryText extends BinaryRoot<String> {
	}

	@Entity(name = "BinarySharedNumber")
	static class BinaryNumber extends BinaryRoot<Integer> {
	}

	@Entity(name = "ConflictingBranchNumber")
	@OverrideStorage
	static class ConflictingBranchNumber extends SharedGenericInheritanceTest.Between<Integer> {
	}

	@Entity(name = "AbstractUntyped")
	abstract static class AbstractUntyped<T> extends UntypedRoot<T> {
	}

	@Entity(name = "RegisteredFirstText")
	@TypeRegistration(basicClass = String.class, userType = SharedGenericRelationalMappingTest.SqlStringType.class)
	static class RegisteredFirstText extends UntypedRoot<String> {
	}

	@Entity(name = "RegisteredSecondText")
	static class RegisteredSecondText extends UntypedRoot<String> {
	}

	@Entity(name = "UntypedNumber")
	static class UntypedNumber extends UntypedRoot<Integer> {
	}

	@Entity(name = "NarrowConverterRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class NarrowConverterRoot<T extends Serializable> {
		@Id
		Long id;
		@Convert(converter = PrefixStringConverter.class)
		T payload;
	}

	@Entity(name = "NarrowConverterText")
	static class NarrowText extends NarrowConverterRoot<String> {
	}

	@Entity(name = "NarrowConverterNumber")
	static class NarrowNumber extends NarrowConverterRoot<Integer> {
	}

	@Entity(name = "CompatibleGenericText")
	@OverrideStorage(SqlTypes.VARBINARY)
	static class CompatibleText extends SharedGenericRelationalMappingTest.Root<String> {
	}

	@Entity(name = "ConflictingGenericNumber")
	@OverrideStorage
	static class ConflictingNumber extends SharedGenericRelationalMappingTest.Root<Integer> {
	}

	@Target(TYPE)
	@Retention(RUNTIME)
	@TypeBinderType(binder = OverrideBinder.class)
	@interface OverrideStorage {
		int value() default SqlTypes.VARCHAR;
	}

	public static class OverrideBinder implements TypeBinder<OverrideStorage> {
		@Override
		public void bind(OverrideStorage annotation, EntityBindingContext context) {
			final var value = (BasicValue) context.getPersistentClass().getProperty( "payload" ).getValue();
			value.setExplicitJdbcTypeCode( annotation.value() );
		}
	}

	@Converter(autoApply = true)
	public static class PrefixStringConverter implements AttributeConverter<String, String> {
		@Override
		public String convertToDatabaseColumn(String value) {
			return value == null ? null : "prefix:" + value;
		}

		@Override
		public String convertToEntityAttribute(String value) {
			return value == null ? null : value.substring( "prefix:".length() );
		}
	}
}

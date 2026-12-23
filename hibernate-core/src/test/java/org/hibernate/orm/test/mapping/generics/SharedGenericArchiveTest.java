package org.hibernate.orm.test.mapping.generics;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.mapping.BasicValue;
import org.hibernate.type.CustomType;
import org.hibernate.type.internal.SharedGenericBasicType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Reconstructs a shared storage group independently for each archive restore.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
@DomainModel(annotatedClasses = {
		SharedGenericRelationalMappingTest.Root.class,
		SharedGenericRelationalMappingTest.Text.class,
		SharedGenericRelationalMappingTest.Number.class,
		SharedGenericRelationalMappingTest.ConvertedRoot.class,
		SharedGenericRelationalMappingTest.ConvertedText.class,
		SharedGenericRelationalMappingTest.ConvertedNumber.class,
		SharedGenericRelationalMappingTest.CustomRoot.class,
		SharedGenericRelationalMappingTest.CustomText.class,
		SharedGenericRelationalMappingTest.CustomNumber.class,
		SharedGenericInheritanceTest.Common.class,
		SharedGenericInheritanceTest.SingleRoot.class,
		SharedGenericInheritanceTest.SingleText.class,
		SharedGenericInheritanceTest.SingleNumber.class,
		SharedGenericInheritanceTest.JoinedRoot.class,
		SharedGenericInheritanceTest.JoinedText.class,
		SharedGenericInheritanceTest.JoinedMiddle.class,
		SharedGenericInheritanceTest.JoinedNumber.class,
		SharedGenericInheritanceTest.ConcreteRoot.class,
		SharedGenericInheritanceTest.ConcreteText.class,
		SharedGenericInheritanceTest.ConcreteNumber.class,
		SharedGenericInheritanceTest.FixedText.class,
		SharedGenericInheritanceTest.Anchor.class,
		SharedGenericInheritanceTest.Between.class,
		SharedGenericInheritanceTest.BranchText.class,
		SharedGenericInheritanceTest.BranchNumber.class,
		SharedGenericMutableCacheTest.Root.class,
		SharedGenericMutableCacheTest.MutableEntity.class,
		SharedGenericMutableCacheTest.NumberEntity.class,
		SharedGenericStorageSelectionTest.UntypedRoot.class,
		SharedGenericStorageSelectionTest.FirstText.class,
		SharedGenericStorageSelectionTest.SecondText.class,
		SharedGenericRelationalMappingTest.SqlRoot.class,
		SharedGenericRelationalMappingTest.SqlText.class,
		SharedGenericJsonTest.Root.class,
		SharedGenericJsonTest.StringRow.class,
		SharedGenericJsonTest.MapRow.class,
		SharedGenericJsonTest.ObjectRow.class
})
@ServiceRegistry(settings = {
		@Setting(name = MappingSettings.METADATA_SERIALIZATION_ENABLED, value = "true"),
		@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"),
		@Setting(name = SchemaToolingSettings.HBM2DDL_AUTO, value = "create-drop")
})
class SharedGenericArchiveTest {
	@Test
	void originalAndTwoIndependentRestores(DomainModelScope scope) {
		final var original = scope.getDomainModel();
		final var registry = original.getMappingResolutionOptions().getServiceRegistry();
		final var bytes = new ByteArrayOutputStream();
		MetadataSerialization.serialize( original ).writeTo( bytes );
		final var canonical = assertGroup( original );
		try ( var factory = SessionFactoryUtil.buildSessionFactory( original ) ) {
			verifyIo( factory );
		}
		BasicValue previous = canonical;
		for ( int i = 0; i < 2; i++ ) {
			final var restored = MetadataSerialization.read(
					new ByteArrayInputStream( bytes.toByteArray() )
			).restore( registry );
			final var restoredCanonical = assertGroup( restored.getMetadata() );
			assertThat( restoredCanonical ).isNotSameAs( canonical ).isNotSameAs( previous );
			assertThat( restoredCanonical.requireResolution() ).isNotSameAs( canonical.requireResolution() );
			previous = restoredCanonical;
			try ( var factory = restored.buildSessionFactory() ) {
				verifyIo( factory );
			}
		}
	}

	@Test
	void inferredRegistrationSurvivesTwoIndependentRestores() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.applySetting( SchemaToolingSettings.HBM2DDL_AUTO, "create-drop" ).build() ) {
			final var original = MetadataBuildingTestHelper.buildMetadata(
					registry,
					SharedGenericStorageSelectionTest.UntypedRoot.class,
					SharedGenericStorageSelectionTest.RegisteredFirstText.class,
					SharedGenericStorageSelectionTest.RegisteredSecondText.class
			);
			final var archive = new ByteArrayOutputStream();
			MetadataSerialization.serialize( original ).writeTo( archive );
			BasicValue previous = null;
			for ( int i = 0; i < 3; i++ ) {
				final var metadata = i == 0 ? original : MetadataSerialization.read(
						new ByteArrayInputStream( archive.toByteArray() )
				).restore( registry ).getMetadata();
				final var root = (BasicValue) metadata.getEntityBinding( SharedGenericStorageSelectionTest.UntypedRoot.class.getName() )
						.getProperty( "payload" ).getValue();
				assertThat( root ).isNotSameAs( previous );
				previous = root;
				final var storage = ((SharedGenericBasicType<?>) root.requireResolution().getJdbcMapping()).getStorageMapping();
				assertThat( storage ).isInstanceOf( CustomType.class );
				assertThat( ((CustomType<?>) storage).getUserType() )
						.isInstanceOf( SharedGenericRelationalMappingTest.SqlStringType.class );
				for ( var applicationClass : new Class<?>[] {
						SharedGenericStorageSelectionTest.RegisteredFirstText.class,
						SharedGenericStorageSelectionTest.RegisteredSecondText.class
				} ) {
					final var value = (BasicValue) metadata.getEntityBinding( applicationClass.getName() )
							.getProperty( "payload" ).getValue();
					assertThat( value.getRelationalDeclaration() ).isSameAs( root );
					assertThat( value.getRegisteredCustomTypeDomainName() ).isEqualTo( String.class.getName() );
					assertThat( value.requireResolution().getDomainJavaType().getJavaTypeClass() ).isEqualTo( String.class );
				}
				try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
					factory.inTransaction( session -> {
						final var text = new SharedGenericStorageSelectionTest.RegisteredFirstText();
						text.id = 1L;
						text.payload = "registered";
						session.persist( text );
					} );
					factory.inTransaction( session -> assertThat( session.createSelectionQuery(
							"select e.payload from UntypedSharedRoot e", Object.class
					).getResultList() ).containsExactly( "registered" ) );
				}
			}
		}
	}

	private static BasicValue assertGroup(Metadata metadata) {
		final var root = (BasicValue) metadata.getEntityBinding(
				SharedGenericRelationalMappingTest.Root.class.getName()
		).getProperty( "payload" ).getValue();
		for ( var type : new Class<?>[] {
				SharedGenericRelationalMappingTest.Text.class,
				SharedGenericRelationalMappingTest.Number.class
		} ) {
			final var application = (BasicValue) metadata.getEntityBinding( type.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( application.getRelationalDeclaration() ).isSameAs( root );
			assertThat( application.requireResolution().getJdbcType() ).isSameAs( root.requireResolution().getJdbcType() );
		}
		for ( var rootClass : new Class<?>[] {
				SharedGenericInheritanceTest.SingleRoot.class,
				SharedGenericInheritanceTest.JoinedRoot.class,
				SharedGenericInheritanceTest.ConcreteRoot.class,
				SharedGenericMutableCacheTest.Root.class
		} ) {
			final var value = (BasicValue) metadata.getEntityBinding( rootClass.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( value ).isNotSameAs( root );
			assertThat( value.requireResolution().getJdbcType().isBinary() ).isTrue();
		}
		final var nativeValue = (BasicValue) metadata.getEntityBinding( SharedGenericInheritanceTest.FixedText.class.getName() )
				.getProperty( "payload" ).getValue();
		assertThat( nativeValue.requireResolution().getJdbcType().isString() ).isTrue();
		final var text = (BasicValue) metadata.getEntityBinding( SharedGenericInheritanceTest.BranchText.class.getName() )
				.getProperty( "payload" ).getValue();
		final var number = (BasicValue) metadata.getEntityBinding( SharedGenericInheritanceTest.BranchNumber.class.getName() )
				.getProperty( "payload" ).getValue();
		assertThat( text.getRelationalDeclaration() ).isNotNull().isSameAs( number.getRelationalDeclaration() );
		assertThat( text.requireResolution().getJdbcType().isBinary() ).isTrue();
		final var jsonRoot = (BasicValue) metadata.getEntityBinding( SharedGenericJsonTest.Root.class.getName() )
				.getProperty( "payload" ).getValue();
		final var rawJson = ((SharedGenericBasicType<?>) jsonRoot.requireResolution().getJdbcMapping()).getStorageMapping();
		for ( var jsonClass : new Class<?>[] { SharedGenericJsonTest.StringRow.class, SharedGenericJsonTest.MapRow.class } ) {
			final var json = (BasicValue) metadata.getEntityBinding( jsonClass.getName() ).getProperty( "payload" ).getValue();
			assertThat( json.getRelationalDeclaration() ).isSameAs( jsonRoot );
			assertThat( ((SharedGenericBasicType<?>) json.requireResolution().getJdbcMapping()).getStorageMapping() )
					.isSameAs( rawJson );
		}

		return root;
	}

	private static void verifyIo(SessionFactory factory) {
		factory.inTransaction( session -> {
			final var text = new SharedGenericRelationalMappingTest.Text();
			text.id = 1L;
			text.payload = "42";
			session.persist( text );
			final var number = new SharedGenericRelationalMappingTest.Number();
			number.id = 2L;
			number.payload = 42;
			session.persist( number );
			final var converted = new SharedGenericRelationalMappingTest.ConvertedText();
			converted.id = 3L;
			converted.payload = "converted";
			session.persist( converted );
			final var custom = new SharedGenericRelationalMappingTest.CustomText();
			custom.id = 4L;
			custom.payload = "custom";
			session.persist( custom );
			final var mutable = new SharedGenericMutableCacheTest.MutableEntity();
			mutable.id = 10L;
			mutable.payload = new SharedGenericMutableCacheTest.Payload( "original" );
			session.persist( mutable );
			final var joined = new SharedGenericInheritanceTest.JoinedNumber();
			joined.id = 11L;
			joined.payload = 42;
			session.persist( joined );
			final var fixed = new SharedGenericInheritanceTest.FixedText();
			fixed.id = 12L;
			fixed.payload = "native";
			session.persist( fixed );
			final var inferred = new SharedGenericStorageSelectionTest.FirstText();
			inferred.id = 13L;
			inferred.payload = "inferred";
			session.persist( inferred );
			final var sql = new SharedGenericRelationalMappingTest.SqlText();
			sql.id = 14L;
			sql.payload = "transformed";
			session.persist( sql );
			final var branchText = new SharedGenericInheritanceTest.BranchText();
			branchText.id = 15L;
			branchText.payload = "42";
			session.persist( branchText );
			final var branchNumber = new SharedGenericInheritanceTest.BranchNumber();
			branchNumber.id = 16L;
			branchNumber.payload = 42;
			session.persist( branchNumber );
			final var jsonText = new SharedGenericJsonTest.StringRow();
			jsonText.id = 17L;
			jsonText.payload = "{\"book\":\"archive\"}";
			session.persist( jsonText );
			final var jsonMap = new SharedGenericJsonTest.MapRow();
			jsonMap.id = 18L;
			jsonMap.payload = new HashMap<>( Map.of( "book", "map" ) );
			session.persist( jsonMap );

		} );
		factory.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select g.payload from SharedGenericRoot g order by g.id",
					Serializable.class
			).getResultList() ).containsExactly( "42", 42 );
			assertThat( session.find( SharedGenericRelationalMappingTest.ConvertedText.class, 3L ).payload )
					.isEqualTo( "converted" );
			assertThat( session.find( SharedGenericRelationalMappingTest.CustomText.class, 4L ).payload )
					.isEqualTo( "custom" );
			session.doWork( connection -> {
				try ( var statement = connection.prepareStatement( "select payload from custom_generic_text where id = 4" );
						var rows = statement.executeQuery() ) {
					assertThat( rows.next() ).isTrue();
					assertThat( rows.getBytes( 1 )[0] ).isEqualTo( (byte) 90 );
				}
			} );
			session.find( SharedGenericRelationalMappingTest.Text.class, 1L ).payload = "updated";
			session.find( SharedGenericMutableCacheTest.MutableEntity.class, 10L ).payload.label = "changed";
			assertThat( session.find( SharedGenericInheritanceTest.JoinedNumber.class, 11L ).payload ).isEqualTo( 42 );
			assertThat( session.find( SharedGenericInheritanceTest.FixedText.class, 12L ).payload ).isEqualTo( "native" );
			assertThat( session.createSelectionQuery(
					"select e.payload from UntypedSharedRoot e", Object.class
			).getSingleResult() ).isEqualTo( "inferred" );
			assertThat( session.createSelectionQuery(
					"select upper(e.payload) from SqlGenericRoot e", String.class
			).getSingleResult() ).isEqualTo( "TRANSFORMED" );
			assertThat( session.createSelectionQuery(
					"from SharedAnchor a order by a.id", SharedGenericInheritanceTest.Anchor.class
			).getResultList() ).hasSize( 2 );
			assertThat( session.find( SharedGenericInheritanceTest.BranchNumber.class, 16L ).payload ).isEqualTo( 42 );
			assertThat( session.find( SharedGenericJsonTest.StringRow.class, 17L ).payload )
					.contains( "\"book\"", "\"archive\"" );
			assertThat( session.createSelectionQuery(
					"select e.payload from JsonGenericRoot e where e.id = 17", Object.class
			).getSingleResult() ).isEqualTo( Map.of( "book", "archive" ) );
			session.find( SharedGenericJsonTest.MapRow.class, 18L ).payload.put( "changed", "yes" );
			session.find( SharedGenericJsonTest.StringRow.class, 17L ).payload = "null";

		} );
		factory.inTransaction( session -> {
			assertThat( session.find( SharedGenericJsonTest.MapRow.class, 18L ).payload ).containsEntry( "changed", "yes" );
			assertThat( session.find( SharedGenericJsonTest.StringRow.class, 17L ).payload ).isEqualTo( "null" );
		} );

		factory.inTransaction( session -> assertThat( session.find(
				SharedGenericMutableCacheTest.MutableEntity.class, 10L
		).payload.label ).isEqualTo( "changed" ) );
		factory.inTransaction( session -> assertThat( session.find(
				SharedGenericRelationalMappingTest.Text.class,
				1L
		).payload ).isEqualTo( "updated" ) );
	}
}

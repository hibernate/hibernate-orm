package org.hibernate.orm.test.idgen.n_ative.local;


import org.hibernate.generator.Generator;
import org.hibernate.id.IdentityGenerator;
import org.hibernate.id.NativeGenerator;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.id.enhanced.TableGenerator;
import org.hibernate.id.uuid.UuidGenerator;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.SimpleValue;
import org.hibernate.orm.test.idgen.GeneratorSettingsImpl;
import org.hibernate.testing.util.uuid.IdGeneratorCreationContext;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("JUnitMalformedDeclaration")
@SessionFactory
@DomainModel(annotatedClasses = NativeGeneratorMemberTest.NativeEntity.class)
public class NativeGeneratorMemberTest {
	@AfterEach
	void dropTestData(SessionFactoryScope factoryScope) {
		factoryScope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void test(DomainModelScope domainModelScope, SessionFactoryScope scope) {
		scope.inTransaction(s -> s.persist(new NativeEntity()));

		final PersistentClass entityBinding = domainModelScope.getEntityBinding( NativeEntity.class );
		final Property idProperty = entityBinding.getIdentifierProperty();
		final SimpleValue identifier = (SimpleValue) entityBinding.getIdentifier();
		final var creationContext =
				new IdGeneratorCreationContext( domainModelScope.getDomainModel(), entityBinding.getRootClass() );

		final var nativeStrategy = creationContext.getDatabase().getDialect().getNativeValueGenerationStrategy();
		final Class<? extends Generator> expectedClass = switch ( nativeStrategy ) {
			case IDENTITY -> IdentityGenerator.class;
			case AUTO, SEQUENCE -> SequenceStyleGenerator.class;
			case TABLE -> TableGenerator.class;
			case UUID -> UuidGenerator.class;
		};
		assertThat( identifier.getCustomIdGeneratorCreator().getGeneratorClass( creationContext ) )
				.isEqualTo( expectedClass );

		final Generator generator = GeneratorSettingsImpl.createIdentifierGenerator(
				identifier,
				domainModelScope.getDomainModel().getDatabase().getDialect(),
				entityBinding.getRootClass(),
				idProperty,
				domainModelScope.getDomainModel()
		);
		assertThat( generator ).isInstanceOf( NativeGenerator.class );
		assertThat( ((NativeGenerator) generator).getGenerationType() ).isEqualTo( nativeStrategy );
	}

	@Entity(name = "NativeEntity")
	public static class NativeEntity {
		@Id @GeneratedValue
		@org.hibernate.annotations.NativeGenerator
		long id;
		String data;
	}
}

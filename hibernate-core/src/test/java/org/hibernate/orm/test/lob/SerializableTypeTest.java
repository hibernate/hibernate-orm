package org.hibernate.orm.test.lob;

import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.SybaseASEDialect;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;


/**
 * Tests of {@link org.hibernate.type.SerializableType}
 *
 * @author Steve Ebersole
 */
@SuppressWarnings("JUnitMalformedDeclaration")
@ServiceRegistry(settings = @Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"))
@DomainModel(
		xmlMappings = "org/hibernate/orm/test/lob/SerializableMappings.hbm.xml"
)
@SessionFactory
public class SerializableTypeTest {

	@Test
	@SkipForDialect(dialectClass = SybaseASEDialect.class, reason = "HHH-6425")
	public void testNewSerializableType(SessionFactoryScope scope) {
		final String initialPayloadText = "Initial payload";
		final String changedPayloadText = "Changed payload";
		final String empty = "";

		var serializableHolder = scope.fromTransaction(session -> {
			var holder = new SerializableHolder();
			session.persist( holder );
			return holder;
		} );

		var id = serializableHolder.getId();

		scope.inTransaction( session -> {
			var holder = session.find( SerializableHolder.class, id );
			assertNull( holder.getSerialData() );
			holder.setSerialData( new SerializableData( initialPayloadText ) );
		} );

		scope.inTransaction(session -> {
			var holder = session.find( SerializableHolder.class, id );
			var serialData = (SerializableData) holder.getSerialData();
			assertEquals( initialPayloadText, serialData.getPayload() );
			holder.setSerialData( new SerializableData( changedPayloadText ) );
		} );

		scope.inTransaction(session -> {
			var holder = session.find( SerializableHolder.class, id );
			var serialData = (SerializableData) holder.getSerialData();
			assertEquals( changedPayloadText, serialData.getPayload() );
			holder.setSerialData( null );
		} );

		scope.inTransaction(session -> {
			var holder = session.find( SerializableHolder.class, id );
			assertNull( holder.getSerialData() );
			holder.setSerialData( new SerializableData( empty ) );
		} );

		scope.inTransaction( session -> {
			var holder = session.find( SerializableHolder.class, id );
			var serialData = (SerializableData) holder.getSerialData();
			assertEquals( empty, serialData.getPayload() );
			session.remove( holder );
		} );
	}

}

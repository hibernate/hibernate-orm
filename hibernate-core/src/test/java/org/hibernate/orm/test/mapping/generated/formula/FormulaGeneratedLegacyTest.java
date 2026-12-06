package org.hibernate.orm.test.mapping.generated.formula;

import org.hibernate.annotations.Formula;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.SQLInsert;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.BatchSettings.STATEMENT_BATCH_SIZE;
import static org.hibernate.cfg.FlushSettings.FLUSH_QUEUE_TYPE;

@DomainModel(annotatedClasses = FormulaGeneratedLegacyTest.Item.class)
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = FLUSH_QUEUE_TYPE, value = "legacy"),
		@Setting(name = STATEMENT_BATCH_SIZE, value = "5")
})
class FormulaGeneratedLegacyTest {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void generatedFormulaIsSelectedAfterInsert(SessionFactoryScope scope) {
		var persister = scope.getSessionFactory().getMappingMetamodel().getEntityDescriptor( Item.class );
		assertThat( persister.getInsertDelegate() ).isNull();
		scope.inTransaction( session -> {
			var item = new Item();
			item.id = 1L;
			item.quantity = 3;
			session.persist( item );
			session.flush();
			assertThat( item.total ).isEqualTo( 6 );
		} );
	}

	@Entity(name = "FormulaItem")
	@Table(name = "formula_item")
	@SQLInsert(sql = "insert into formula_item (quantity, id) values (?, ?)")
	static class Item {
		@Id
		Long id;
		int quantity;
		@Generated
		@Formula("quantity * 2")
		Integer total;
	}
}

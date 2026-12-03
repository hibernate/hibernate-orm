package org.hibernate.orm.test.entitygraph;

import java.util.ArrayList;
import java.util.List;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import org.hibernate.FetchMethod;
import org.hibernate.Hibernate;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses={NestedJoinTableReusedOwnerReviewTest.Owner.class, NestedJoinTableReusedOwnerReviewTest.Target.class})
@SessionFactory(useCollectingStatementInspector=true)
@JiraKey("HHH-21337")
class NestedJoinTableReusedOwnerReviewTest {
	@AfterEach void cleanup(SessionFactoryScope scope) { scope.getSessionFactory().getSchemaManager().truncate(); }
	@ParameterizedTest @EnumSource(value=FetchMethod.class, names={"BY_ID", "NESTED"})
	void ownerFirstLoadedAsRoot(FetchMethod method, SessionFactoryScope scope) {
		scope.inTransaction(s -> {
			var parent = new Owner(); parent.id=1L;
			var child = new Owner(); child.id=2L; child.parent=parent;
			var target = new Target(); target.id=3L;
			s.persist(target); parent.targets.add(target); s.persist(parent); s.persist(child);
		});
		scope.getCollectingStatementInspector().clear();
		var owners = scope.fromTransaction(s -> {
			var graph=s.createEntityGraph(Owner.class);
			graph.addSubgraph("parent").addAttributeNode("targets").addOption(method);
			return s.createSelectionQuery("from NjroOwner o left join fetch o.parent order by o.id", graph).getResultList();
		});
		assertThat(owners).hasSize(2);
		assertThat(owners.get(1).parent).isSameAs(owners.get(0));
		assertThat(Hibernate.isInitialized(owners.get(1).parent.targets)).isTrue();
		assertThat(owners.get(1).parent.targets).hasSize(1);
	}
	@Entity(name="NjroOwner") static class Owner {
		@Id Long id;
		@ManyToOne(fetch=FetchType.LAZY) Owner parent;
		@ManyToMany List<Target> targets=new ArrayList<>();
	}
	@Entity(name="NjroTarget") static class Target {
		@Id Long id;
	}
}

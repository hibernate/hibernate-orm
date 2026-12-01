package org.hibernate.orm.test.graph;

import org.hibernate.cfg.GraphParserSettings;
import org.hibernate.graph.EntityGraphs;
import org.hibernate.orm.test.graph.entity.GraphParsingTestEntity;

import org.hibernate.orm.test.graph.entity.GraphParsingTestSubentity;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;

import jakarta.persistence.EntityGraph;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;


@Jpa(
		annotatedClasses = {
				GraphParsingTestEntity.class,
				GraphParsingTestSubentity.class
		},
		integrationSettings = {
				@Setting(name = GraphParserSettings.GRAPH_PARSER_MODE, value = "modern")
		}
)
public class EntityGraphsTest extends AbstractEntityGraphTest {

	@Test
	public void testEqualLinksWithSubclassesEqual(EntityManagerFactoryScope scope) {
		EntityGraph<GraphParsingTestEntity> a = parseGraph(
				"linkToOne(name), linkToOne:GraphParsingTestSubentity(description)", scope );
		EntityGraph<GraphParsingTestEntity> b = parseGraph(
				"linkToOne:GraphParsingTestSubentity(description), linkToOne(name)", scope );
		assertThat( EntityGraphs.areEqual( a, b ) ).isTrue();
	}

	@Test
	public void testDifferentLinksEqual3(EntityManagerFactoryScope scope) {
		EntityGraph<GraphParsingTestEntity> a = parseGraph(
				"linkToOne(name), linkToOne:GraphParsingTestSubentity(description)", scope );
		EntityGraph<GraphParsingTestEntity> b = parseGraph( "linkToOne(name, description)", scope );
		assertThat( EntityGraphs.areEqual( a, b ) ).isFalse();
	}

	@Test
	@JiraKey("HHH-16428")
	public void testNullSubgraphsRequireMatchingKeys() {
		assertThat( EntityGraphs.areEqual(
				singletonMap( GraphParsingTestEntity.class, null ),
				singletonMap( GraphParsingTestEntity.class, null ) ) ).isTrue();
		assertThat( EntityGraphs.areEqual(
				singletonMap( GraphParsingTestEntity.class, null ),
				singletonMap( GraphParsingTestSubentity.class, null ) ) ).isFalse();
		assertThat( EntityGraphs.areEqual(
				singletonMap( GraphParsingTestSubentity.class, null ),
				singletonMap( GraphParsingTestEntity.class, null ) ) ).isFalse();
	}

	@Test
	@JiraKey("HHH-16428")
	public void testMissingAndNullSubgraphsDiffer() {
		assertThat( EntityGraphs.areEqual(
				emptyMap(), singletonMap( GraphParsingTestEntity.class, null ) ) ).isFalse();
		assertThat( EntityGraphs.areEqual(
				singletonMap( GraphParsingTestEntity.class, null ), emptyMap() ) ).isFalse();
	}


}

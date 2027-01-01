package org.hibernate.orm.test.query.sqm;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.Query;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@JiraKey("HHH-20803")
@DomainModel(annotatedClasses = {
		CachedQueryPlanRetentionTest.Item.class,
		CachedQueryPlanRetentionTest.SpecialItem.class
})
@SessionFactory
class CachedQueryPlanRetentionTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var parent = new SpecialItem();
			parent.id = 1L;
			parent.name = "parent";
			session.persist( parent );
			final var item = new SpecialItem();
			item.id = 2L;
			item.name = "item";
			item.parent = parent;
			session.persist( item );
		} );
		scope.getSessionFactory().getQueryEngine().getInterpretationCache().close();
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void list(SessionFactoryScope scope) {
		assertNothingRetained( scope, session ->
				session.createSelectionQuery( "from Item i where i.parent = :parent", Item.class )
						.setParameter( "parent", session.find( Item.class, 1L ) )
						.getResultList() );
	}

	@Test
	void stream(SessionFactoryScope scope) {
		assertNothingRetained( scope, session -> {
			try ( var stream = session.createSelectionQuery( "from Item i where i.parent = :parent", Item.class )
					.setParameter( "parent", session.find( Item.class, 1L ) )
					.getResultStream() ) {
				stream.toList();
			}
		} );
	}

	@Test
	void implicitJoin(SessionFactoryScope scope) {
		assertNothingRetained( scope, session ->
				session.createSelectionQuery(
								"select i.parent.name from Item i where i.parent.parent is null and i.parent = :parent",
								String.class )
						.setParameter( "parent", session.find( Item.class, 1L ) )
						.setMaxResults( 1 )
						.getResultList() );
	}

	private static void assertNothingRetained(SessionFactoryScope scope, Consumer<SessionImplementor> execution) {
		final var cache = scope.getSessionFactory().getQueryEngine().getInterpretationCache();
		scope.inTransaction( execution );
		assertNotEquals( 0, cache.getNumberOfCachedQueryPlans() );
		assertNull( findExecutionState( cache ) );
	}

	private static String findExecutionState(Object root) {
		final Map<Object, String> paths = new IdentityHashMap<>();
		final var queue = new ArrayDeque<>();
		paths.put( root, root.getClass().getSimpleName() );
		queue.add( root );
		while ( !queue.isEmpty() ) {
			final Object current = queue.remove();
			final String path = paths.get( current );
			if ( current instanceof SharedSessionContractImplementor
					|| current instanceof Query<?>
					|| current instanceof Item ) {
				return path;
			}
			if ( !isShared( current ) ) {
				references( current ).forEach( (name, value) -> {
					if ( value != null && paths.putIfAbsent( value, path + "." + name + ":" + value.getClass().getSimpleName() ) == null ) {
						queue.add( value );
					}
				} );
			}
		}
		return null;
	}

	private static boolean isShared(Object object) {
		return object instanceof SessionFactoryImplementor
			|| object instanceof ServiceRegistry
			|| object instanceof EntityPersister
			|| object instanceof CollectionPersister
			|| object instanceof Class<?>
			|| object instanceof ClassLoader
			|| object instanceof Thread
			|| object instanceof Enum<?>;
	}

	private static Map<String, Object> references(Object object) {
		if ( object instanceof Object[] array ) {
			return indexed( Arrays.asList( array ) );
		}
		else if ( object instanceof Map<?, ?> map ) {
			final var references = indexed( map.keySet() );
			map.values().forEach( value -> references.put( "value" + references.size(), value ) );
			return references;
		}
		else if ( object instanceof Collection<?> collection ) {
			return indexed( collection );
		}
		else if ( object.getClass().getName().startsWith( "org.hibernate." ) ) {
			return fields( object );
		}
		else {
			return Collections.emptyMap();
		}
	}

	private static Map<String, Object> indexed(Collection<?> elements) {
		final Map<String, Object> references = new HashMap<>();
		elements.forEach( element -> references.put( "element" + references.size(), element ) );
		return references;
	}

	private static Map<String, Object> fields(Object object) {
		final Map<String, Object> references = new HashMap<>();
		for ( Class<?> type = object.getClass(); type != null && type != Object.class; type = type.getSuperclass() ) {
			for ( Field field : type.getDeclaredFields() ) {
				if ( !Modifier.isStatic( field.getModifiers() ) && !field.getType().isPrimitive() ) {
					try {
						field.setAccessible( true );
						references.put( type.getSimpleName() + "." + field.getName(), field.get( object ) );
					}
					catch (ReflectiveOperationException | RuntimeException e) {
						throw new AssertionError( "Could not read " + field, e );
					}
				}
			}
		}
		return references;
	}

	@Entity(name = "Item")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class Item {
		@Id
		Long id;
		String name;
		@ManyToOne
		Item parent;
	}

	@Entity(name = "SpecialItem")
	static class SpecialItem extends Item {
		String detail;
	}
}

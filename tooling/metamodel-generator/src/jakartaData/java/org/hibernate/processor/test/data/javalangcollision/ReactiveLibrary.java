package org.hibernate.processor.test.data.javalangcollision;

import io.smallrye.mutiny.Uni;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Repository;
import org.hibernate.reactive.mutiny.Mutiny;

@Repository
public interface ReactiveLibrary {

	Mutiny.StatelessSession session();

	@Insert
	Uni<java.lang.Void> insert(Book book);

	@Insert
	Uni<java.lang.Void> insertAll(Book[] books);
}

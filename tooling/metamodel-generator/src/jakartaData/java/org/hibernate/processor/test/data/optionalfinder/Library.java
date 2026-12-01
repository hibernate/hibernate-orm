package org.hibernate.processor.test.data.optionalfinder;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.enterprise.concurrent.Asynchronous;

@Repository
public interface Library {
	@Find
	Optional<Book> byTitle(String title);

	@Find
	Optional<Book> byPublisherName(@By("publisher.name") String name);

	@Find
	@Asynchronous
	CompletionStage<Optional<Book>> byTitleAsync(String title);
}

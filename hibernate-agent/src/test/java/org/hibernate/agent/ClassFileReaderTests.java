package org.hibernate.agent;

import java.io.IOException;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests what the agent reads from the bytes of a class to tell whether the
/// class might need enhancement.
///
/// @author Steve Ebersole
public class ClassFileReaderTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void managedAnnotations() throws IOException {
		assertThat( ClassFileReader.mentionsManagedAnnotation( bytesOf( Book.class ) ) ).isTrue();
		assertThat( ClassFileReader.mentionsManagedAnnotation( bytesOf( Base.class ) ) ).isTrue();
		assertThat( ClassFileReader.mentionsManagedAnnotation( bytesOf( Part.class ) ) ).isTrue();
		assertThat( ClassFileReader.mentionsManagedAnnotation( bytesOf( Editor.class ) ) ).isFalse();
		assertThat( ClassFileReader.mentionsManagedAnnotation( new byte[0] ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void ownersOfTheFieldsAClassRefersTo() throws IOException {
		assertThat( ClassFileReader.fieldOwners( bytesOf( Editor.class ) ) )
				.containsExactlyInAnyOrder( Book.class.getName(), Part.class.getName() );
		// a class is not an owner for itself, and calling a method is not a field access
		assertThat( ClassFileReader.fieldOwners( bytesOf( Book.class ) ) ).isEmpty();
		assertThat( ClassFileReader.fieldOwners( bytesOf( Caller.class ) ) ).isEmpty();
		// constants which take two entries of the constant pool
		assertThat( ClassFileReader.fieldOwners( bytesOf( Wide.class ) ) ).containsExactly( Book.class.getName() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21453")
	void bytesWhichAreNotAClassFile() {
		assertThat( ClassFileReader.fieldOwners( new byte[0] ) ).isEmpty();
		assertThat( ClassFileReader.fieldOwners( new byte[] { 1, 2, 3 } ) ).isEmpty();
		final var garbage = new byte[64];
		garbage[9] = 5;
		garbage[10] = 99;
		assertThat( ClassFileReader.fieldOwners( garbage ) ).isEmpty();
	}

	private static byte[] bytesOf(Class<?> type) throws IOException {
		try ( var stream = type.getClassLoader().getResourceAsStream( type.getName().replace( '.', '/' ) + ".class" ) ) {
			return stream.readAllBytes();
		}
	}

	@MappedSuperclass
	public static class Base {
		@Id
		public Long id;
	}

	@Entity(name = "Book")
	public static class Book extends Base {
		public String title;

		public String getTitle() {
			return title;
		}
	}

	@Embeddable
	public static class Part {
		public String name;
	}

	public static class Editor {
		public static void edit(Book book, Part part) {
			book.title = part.name;
		}
	}

	public static class Caller {
		public static String read(Book book) {
			return book.getTitle();
		}
	}

	public static class Wide {
		public static double scale(Book book, long factor) {
			return book.title.length() * 123456789012L * 2.5d + factor;
		}
	}
}

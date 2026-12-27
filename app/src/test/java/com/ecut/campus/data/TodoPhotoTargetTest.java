package com.ecut.campus.data;

import static org.junit.Assert.*;
import org.junit.Test;

public class TodoPhotoTargetTest {
    @Test public void removedTargetDoesNotRedirectResultToSimilarTodo() {
        CourseTodo book = new CourseTodo();
        String target = book.add("测试课", "同名作业", "").id;
        book.remove(target);
        CourseTodo.Item other = book.add("测试课", "同名作业", "");
        assertFalse(book.addPhoto(target, "new.jpg"));
        assertTrue(other.photos.isEmpty());
    }

    @Test public void duplicateDeliveryLeavesOneReferenceAndKeepsOtherPhotos() {
        CourseTodo book = new CourseTodo();
        CourseTodo.Item target = book.add("测试课", "作业", "");
        assertTrue(book.addPhoto(target.id, "old.jpg"));
        assertTrue(book.addPhoto(target.id, "new.jpg"));
        book.addPhoto(target.id, "new.jpg");
        assertEquals(java.util.List.of("old.jpg", "new.jpg"), target.photos);
    }
}

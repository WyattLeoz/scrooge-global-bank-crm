package com.scrooge.crm.clientrequest.api.dto;

public record PageMetadata(int number, int size, long totalElements, int totalPages) {
}
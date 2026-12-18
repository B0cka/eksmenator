package com.B0cka.hints.ai;

public interface ChatModel {

    String complete(String prompt);
    String provider();
    String model();
}

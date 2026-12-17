package gratis;

sealed interface Counter permits Window, Ring {
    long weight();
}

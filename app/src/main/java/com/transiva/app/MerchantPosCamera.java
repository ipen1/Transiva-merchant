package com.transiva.app;

final class MerchantPosCamera {
    private String lastCode="";
    private long lastSeen;

    boolean accepts(String code,long now) {
        if(code==null||code.isEmpty())return false;
        boolean repeated=code.equals(lastCode)&&now-lastSeen<950L;
        lastCode=code;
        lastSeen=now;
        return !repeated;
    }

    void reset() {
        lastCode="";
        lastSeen=0;
    }

}

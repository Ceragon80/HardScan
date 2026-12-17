package dev.hardscan.radio;

/** Android-free fake chooser and consent decoder. No network, tokens or real accounts. */
public final class CloudAuthTest implements CloudAuth.Receiver {
    String outcome;
    int parsed, status, error;
    boolean pending;
    public void account(){outcome="AUTHORIZE";}
    public void fail(String reason){outcome=reason;}
    public void consent(){
        parsed++;
        if(error!=0){fail(CloudAuth.google("Согласие Google · Android "+status,error));return;}
        if(CloudAuth.accept(status,pending,this))outcome=CloudAuth.grant(false,true,true,true);
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    void run(boolean consent,int result,boolean data,boolean account,int api,String expected) {
        outcome=null; parsed=0; status=result; pending=account; error=api;
        CloudAuth.result(consent,result,data,this);
        check(outcome!=null && outcome.contains(expected));
        check(parsed==(consent && data?1:0));
        if(result!=-1 || !account || !consent)check(!"FOLDER".equals(outcome));
    }
    public static void main(String[] args){
        CloudAuthTest t=new CloudAuthTest();
        t.run(false,0,false,false,0,"Android 0");
        t.run(false,-1,false,false,0,"без результата");
        t.run(false,-1,true,false,0,"AUTHORIZE");
        t.run(true,0,false,true,0,"без результата");
        t.run(true,-1,false,true,0,"без результата");
        t.run(true,0,true,true,10,"Google 10");
        t.run(true,0,true,false,7,"Google 7");
        t.run(true,0,true,true,0,"Android 0");
        t.run(true,2,true,true,0,"Android 2");
        t.run(true,-1,true,false,0,"FLOW_RESET");
        t.run(true,-1,true,true,0,"FOLDER");
        for(int n:new int[]{1,2,3,9,18,99}) check(CloudAuth.services(n).contains("services "+n));
        for(int n:new int[]{4,5,7,10,15,16,17,999}) check(CloudAuth.google("Авторизация",n).contains("Google "+n));
        check(CloudAuth.grant(true,false,false,false).equals("RESOLVE"));
        check(CloudAuth.grant(true,true,false,false).startsWith("RESOLUTION_LOOP"));
        check(CloudAuth.grant(false,false,false,true).startsWith("NO_TOKEN"));
        check(CloudAuth.grant(false,false,true,false).startsWith("NO_SCOPE"));
        check(CloudAuth.grant(false,false,true,true).equals("FOLDER"));
        System.out.println("PASS 11 result routes, 6 Play services codes, 8 Google codes, 5 grant paths");
    }
}

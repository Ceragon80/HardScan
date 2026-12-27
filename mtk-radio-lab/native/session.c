#define _GNU_SOURCE
#include <errno.h>
#include <dirent.h>
#include <fcntl.h>
#include <poll.h>
#include <pty.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <termios.h>
#include <time.h>
#include <unistd.h>
#ifdef HOST_TEST
#define PORT "./ttyGS"
#define WORK "./radio-work"
#else
#include <sys/system_properties.h>
#define PORT "/dev/ttyGS"
#define WORK "/dev/.mtk-radio-lab"
#endif
#define ALT WORK "/swap"
#define JOURNAL WORK "/identity"
#define CONTROL_TIMEOUT 2000
#ifdef HOST_TEST
#define ATCI "./atci"
#define PROC "./proc"
#else
#define ATCI "/dev/socket/adb_atci_socket"
#define PROC "/proc"
#endif
#define ATCI_SERVICE "atcid-daemon-u"
static volatile sig_atomic_t cancelled;
static void cancel(int sig){(void)sig;cancelled=1;}
static void status(const char *text){fprintf(stderr,"%s\n",text);fflush(stderr);}
static long long now(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return (long long)t.tv_sec*1000+t.tv_nsec/1000000;}
/* The port and the socket of the logger; the trial mode (RADIOLAB_ANY="port socket") may name others. */
static char NODE[32]=PORT "3",SOCK[96]="com.mediatek.mdlogger.socket1";
static int any=0;
static int portName(const char *s){return !strncmp(s,PORT,sizeof(PORT)-1)&&s[sizeof(PORT)-1]>='0'&&s[sizeof(PORT)-1]<='9'&&!s[sizeof(PORT)];}
/* -1: set, but not as we write it. */
static int anyModem(void){
    const char *v=getenv("RADIOLAB_ANY");char port[32],sock[96],more;
    if(!v)return 0;
    if(sscanf(v,"%31s %95s %c",port,sock,&more)!=2||!portName(port)||strncmp(sock,"com.mediatek.mdlogger",21)
        ||strspn(sock,"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._")!=strlen(sock))return -1;
    strcpy(NODE,port);strcpy(SOCK,sock);any=1;return 0;
}
/* The name of the logger's process, with the end of line: emdlogger; in the trial mode also emdlogger1, mdlogger and the like. */
static int loggerName(const char *s){return any?!strncmp(s,"emdlogger",9)||!strncmp(s,"mdlogger",8):!strcmp(s,"emdlogger\n");}
static int exchange(void){return syscall(SYS_renameat2,AT_FDCWD,NODE,AT_FDCWD,ALT,2);}
static int recoverLinks(unsigned long long old,unsigned long long newlink){
    struct stat n,a;
    if(lstat(NODE,&n))return -1;
    int has=lstat(ALT,&a)==0;
    if(n.st_ino==newlink && has && a.st_ino==old){
        if(exchange())return -1;
        if(lstat(NODE,&n)||n.st_ino!=old||lstat(ALT,&a))return -1;
    }
    if(n.st_ino!=old||(has && a.st_ino!=newlink))return -1;
    if(has && unlink(ALT))return -1;
    if(unlink(JOURNAL))return -1;
    status("original_link_verified");return 0;
}
static int recover(void){
    FILE *f=fopen(JOURNAL,"r");
    if(!f){
        if(errno!=ENOENT)return -1;
        struct stat orphan;
        if(lstat(ALT,&orphan)==0){if(!S_ISLNK(orphan.st_mode))return -1;return unlink(ALT);}
        return errno==ENOENT?0:-1;
    }
    unsigned long long old,newlink;
    char port[32]="";
    int got=fscanf(f,"%llu %llu %31s",&old,&newlink,port),ok=got==2||(got==3&&portName(port));fclose(f);
    /* The port of the run that has left the journal, not of this one. */
    char mine[32];strcpy(mine,NODE);
    if(got==3&&ok&&strcmp(port,NODE)){strcpy(NODE,port);int bad=recoverLinks(old,newlink);strcpy(NODE,mine);return bad;}
    return ok?recoverLinks(old,newlink):-1;
}
static int own_link(const char *slave,const struct stat *expected){
    struct stat n,a;char old[128]={0};
    if(lstat(NODE,&n))return -1;
    if(expected && (n.st_dev!=expected->st_dev || n.st_ino!=expected->st_ino))return -1;
    if(S_ISLNK(n.st_mode)){
    ssize_t bytes=readlink(NODE,old,sizeof(old)-1);
    if(bytes<10||strncmp(old,"/dev/pts/",9)||strspn(old+9,"0123456789")!=strlen(old+9))return -1;
    }else if(!S_ISCHR(n.st_mode))return -1;
    if(symlink(slave,ALT)||lstat(ALT,&a))return -1;
    int fd=open(WORK "/next",O_WRONLY|O_CREAT|O_TRUNC|O_NOFOLLOW|O_CLOEXEC,0600);
    if(fd<0)return -1;
    int ok=dprintf(fd,"%llu %llu %s\n",(unsigned long long)n.st_ino,(unsigned long long)a.st_ino,NODE)>0 && fsync(fd)==0;
    close(fd);
    if(!ok||rename(WORK "/next",JOURNAL))return -1;
    struct stat check;
    return lstat(NODE,&check)||check.st_ino!=n.st_ino?-1:exchange();
}
static int connect_logger(int stopping){
#ifdef HOST_TEST
    return dup(atoi(getenv(stopping?"TEST_STOP_FD":"TEST_CTRL_FD")));
#else
    (void)stopping;
    int fd=socket(AF_UNIX,SOCK_STREAM|SOCK_CLOEXEC|SOCK_NONBLOCK,0);if(fd<0)return -1;
    struct sockaddr_un addr={.sun_family=AF_UNIX};
    memcpy(addr.sun_path+1,SOCK,strlen(SOCK));
    if(connect(fd,(struct sockaddr*)&addr,(socklen_t)(offsetof(struct sockaddr_un,sun_path)+1+strlen(SOCK)))){
        close(fd);return -1;
    }
    return fd;
#endif
}
static int complete_reply(const char *command,const char *reply){
    if(!strcmp(command,"getstatus"))return !strcmp(reply,"getstatus,1");
    if(!strcmp(command,"deep_start,1"))return !strcmp(reply,"deep_start,1,1");
    if(!strcmp(command,"deep_pause"))return !strcmp(reply,"deep_pause,1");
    return 0;
}
static int route_reason(const char *reason,int error){
    fprintf(stderr,"stock_route_reason=%s errno=%d\n",reason,error);fflush(stderr);return 0;
}
/* Set by argv[5]=force: the link another program has put in place of the port is taken over like our own port. */
static int force=0;
/* A link to a terminal: 1 its owner lives, 0 it is gone and the link is nobody's, -1 something else. */
static int foreign_link(void){
    char to[128]={0};struct stat at;
    ssize_t n=readlink(NODE,to,sizeof(to)-1);
    if(n<10||strncmp(to,"/dev/pts/",9)||strspn(to+9,"0123456789")!=strlen(to+9))return -1;
    return stat(to,&at)==0;
}
static int stock_route_available(int socket_fd,struct stat *node){
    if(lstat(NODE,node))return route_reason("tty_node_stat",errno);
    int link=S_ISLNK(node->st_mode)?foreign_link():-1;
    if(!S_ISCHR(node->st_mode)&&link!=0&&!(link==1&&force))
        return route_reason(S_ISLNK(node->st_mode)?"tty_node_symlink":"tty_node_not_character",0);
    struct ucred peer;
    socklen_t size=sizeof(peer);
    if(getsockopt(socket_fd,SOL_SOCKET,SO_PEERCRED,&peer,&size))return route_reason("logger_socket_peer",errno);
    if(peer.pid<=1)return route_reason("logger_peer_pid",0);
    char proc[64],comm[32]={0};
    snprintf(proc,sizeof(proc),PROC "/%d/comm",peer.pid);
    FILE *file=fopen(proc,"r");
    if(!file)return route_reason("logger_comm_open",errno);
    int got=fgets(comm,sizeof(comm),file)!=NULL;
    int error=ferror(file)?errno:0;
    fclose(file);
    if(!got)return route_reason("logger_comm_read",error);
    if(!loggerName(comm))return route_reason("logger_process_mismatch",0);
    snprintf(proc,sizeof(proc),PROC "/%d/fd",peer.pid);
    DIR *fds=opendir(proc);
    if(!fds)return route_reason("logger_fd_open",errno);
    int available=1;struct dirent *entry;
    while((entry=readdir(fds))){
        if(entry->d_name[0]=='.')continue;
        char target[256];
        ssize_t n=readlinkat(dirfd(fds),entry->d_name,target,sizeof(target)-1);
        if(n<0){if(errno==ENOENT)continue;available=route_reason("logger_fd_readlink",errno);break;}
        target[n]=0;
        struct stat current;
        if(!strncmp(target,"/dev/pts/",9)){available=route_reason("logger_holds_pty",0);break;}
        if(!strcmp(target,NODE)||
           (fstatat(dirfd(fds),entry->d_name,&current,0)==0&&S_ISCHR(node->st_mode)&&S_ISCHR(current.st_mode)&&current.st_rdev==node->st_rdev)){
            available=route_reason("logger_holds_tty",0);break;
        }
    }
    closedir(fds);return available;
}
static int request(int fd,const char *command,char *reply,size_t cap){
    size_t len=strlen(command)+1;
    if(send(fd,command,len,MSG_NOSIGNAL)!=(ssize_t)len)return -1;
    size_t used=0;long long until=now()+CONTROL_TIMEOUT;
    while(used+1<cap){
        int left=(int)(until-now());struct pollfd p={.fd=fd,.events=POLLIN};
        if(left<=0||poll(&p,1,left)<=0){
            if(used && complete_reply(command,reply)){status(reply);status("reply_boundary=timeout");return 0;}
            if(used){reply[used]=0;int printable=strspn(reply,"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789, =_-");
                if((size_t)printable==used)fprintf(stderr,"unterminated_reply=%s\n",reply);}
            return -1;
        }
        ssize_t n=recv(fd,reply+used,cap-1-used,0);
        if(n==0&&used&&complete_reply(command,reply)){status(reply);status("reply_boundary=eof");return 0;}
        if(n<=0)return -1;
        used+=(size_t)n;reply[used]=0;
        if(memchr(reply,0,used))break;
    }
    if(!memchr(reply,0,used)||strncmp(command,reply,len-1)||reply[len-1]!=',')return -1;
    for(size_t i=0;reply[i];i++)if((unsigned char)reply[i]<32||(unsigned char)reply[i]>126) return -1;
    status(reply);return 0;
}
static int idle(const char *reply){
    const char *s=strchr(reply,',');return s && (!strcasecmp(s+1,"idle")||!strcasecmp(s+1,"stopped")||!strcasecmp(s+1,"inactive"));
}
/* While the app stands still (garbage collection, a busy phone, a frozen process) the modem data wait in memory.
   A full backlog loses the newest data and never the capture; only an app silent for ten minutes ends it. */
#ifdef HOST_TEST
#define OUTPUT_STALL_LIMIT_MS 4000
#define BACKLOG_BYTES (64u<<10)
#define CGROUP "./cgroup"
#else
#define OUTPUT_STALL_LIMIT_MS 600000
#define BACKLOG_BYTES (64u<<20)
#define CGROUP "/sys/fs/cgroup"
#endif
#define OUTPUT_STALL_LOG_MS 500

/* Capture length in ms: argv[1] in seconds, 10..3600, or 0: until the app stops it. 30 by default. */
static long long captureMs=30000;
/* Optional argv[2]: file of host writes [u16 LE length][bytes] (ICD+), written into the PTY the way NSG does it: one
   write per chunk, 50 ms apart, starting 1.5 s after the first modem data (emdlogger opens /dev/ttyGS3 twice and calls
   tcflush on it, which drops anything written earlier). */
static const char *injectPath=NULL;
static long long startedAt=0;
static unsigned char injectBuf[65536];
static ssize_t injectLen=-1, injectPos=0;
static int injectChunks=0, injectWritten=0;
static long long injectFirst=-1;
static void injectLoad(void){
    int fd=open(injectPath,O_RDONLY|O_CLOEXEC);
    if(fd<0){fprintf(stderr,"icd_inject_error=open:%d\n",errno);injectLen=0;return;}
    injectLen=read(fd,injectBuf,sizeof(injectBuf));close(fd);
    if(injectLen<=0){fprintf(stderr,"icd_inject_error=read:%d\n",injectLen<0?errno:0);injectLen=0;}
}
/* Writes the next chunk; returns 1 while more remain. */
static int injectNext(int master){
    if(injectLen<0)injectLoad();
    if(injectPos+2>injectLen)return 0;
    size_t n=injectBuf[injectPos]|injectBuf[injectPos+1]<<8;
    if(injectPos+2+(ssize_t)n>injectLen){fprintf(stderr,"icd_inject_error=format\n");injectPos=injectLen;return 0;}
    const unsigned char *b=injectBuf+injectPos+2;size_t done=0;long long until=now()+500;
    while(done<n && now()<until){
        ssize_t w=write(master,b+done,n-done);
        if(w>0)done+=(size_t)w;else if(w<0&&errno!=EINTR&&errno!=EAGAIN){fprintf(stderr,"icd_inject_error=write:%d\n",errno);break;}
    }
    if(injectFirst<0)injectFirst=now()-startedAt;
    injectChunks++;injectWritten+=(int)done;injectPos+=2+(ssize_t)n;
    if(injectPos+2>injectLen){
        fprintf(stderr,"icd_inject=%d/%zd chunks=%d at_ms=%lld..%lld\n",injectWritten,injectLen-2*injectChunks,injectChunks,injectFirst,now()-startedAt);fflush(stderr);
        return 0;
    }
    return 1;
}
/* Optional argv[3]: the app. HyperOS freezes it seconds after another app comes to the front, foreground service or not
   (recording 1798174994711: 78 s); this process is root's and goes on. It reads the state of the app and thaws it. */
static int appPid=0;
static unsigned thaws=0;
static int hold(const char *path,char *was){
    int fd=open(path,O_RDWR|O_CLOEXEC);if(fd<0)return 0;
    char c=0;ssize_t n=pread(fd,&c,1,0);*was=n==1?c:'?';
    int thawed=n==1&&c=='1'&&pwrite(fd,"0",1,0)==1;
    close(fd);return thawed;
}
static void thaw(long long waited,int tell){
    char path[512],line[384],held[16]={0},state='?';size_t levels=0;int thawed=0;
    snprintf(path,sizeof(path),PROC "/%d/cgroup",appPid);
    FILE *f=fopen(path,"re");
    if(f){
        while(fgets(line,sizeof(line),f)){
            line[strcspn(line,"\n")]=0;
            if(strncmp(line,"0::/",4)||strstr(line,".."))continue;
            /* From the group of the process up to that of its user, never the root of all. */
            for(char *g=line+3;g[0]=='/'&&g[1]&&levels<sizeof(held)-1;){
                snprintf(path,sizeof(path),CGROUP "%s/cgroup.freeze",g);
                char was=0;thawed|=hold(path,&was);if(was)held[levels++]=was;
                *strrchr(g,'/')=0;
            }
        }
        fclose(f);
    }
    snprintf(path,sizeof(path),PROC "/%d/stat",appPid);
    f=fopen(path,"re");
    if(f){
        if(fgets(line,sizeof(line),f)){char *end=strrchr(line,')');if(end&&end[1]==' ')state=end[2];}
        fclose(f);
    }
    if(state=='T'&&kill(appPid,SIGCONT)==0)thawed=1;
    if(thawed)thaws++;
    if((thawed&&thaws<=5)||tell){
        fprintf(stderr,"app_wait_ms=%lld state=%c freeze=%s thawed=%d\n",waited,state,held[0]?held:"-",thawed);fflush(stderr);
    }
}

/* Backlog of modem data, dropped by whole frames: AC CA EF 10 | u32 length | 0x10 | u8 stream | 6 bytes | body.
   Beyond a quarter only stream 0 (messages and measurements, a tenth of the data) is kept, so that it lasts for minutes. */
static unsigned char *ring;
static size_t head, used, maxUsed;
static long long lost;
static unsigned char frameHead[16];
static unsigned headBytes;
static size_t frameRest;
static int frameKept;
static void put(const unsigned char *b,size_t n){
    if(n>BACKLOG_BYTES-used){lost+=(long long)n;return;}
    size_t tail=(head+used)%BACKLOG_BYTES, first=n<BACKLOG_BYTES-tail?n:BACKLOG_BYTES-tail;
    memcpy(ring+tail,b,first);memcpy(ring,b+first,n-first);
    used+=n;if(used>maxUsed)maxUsed=used;
}
static void store(const unsigned char *b,size_t n){
    static const unsigned char magic[4]={0xac,0xca,0xef,0x10};
    while(n){
        if(frameRest){
            size_t k=n<frameRest?n:frameRest;
            if(frameKept)put(b,k);else lost+=(long long)k;
            b+=k;n-=k;frameRest-=k;continue;
        }
        if(!headBytes){
            size_t k=0;while(k<n&&b[k]!=magic[0])k++;
            if(k){put(b,k);b+=k;n-=k;continue;}
        }
        if(headBytes<4&&*b!=magic[headBytes]){put(frameHead,headBytes);headBytes=0;continue;}
        frameHead[headBytes++]=*b++;n--;
        if(headBytes<16)continue;
        headBytes=0;
        size_t length=frameHead[4]|frameHead[5]<<8|frameHead[6]<<16|(size_t)frameHead[7]<<24;
        if(frameHead[8]!=0x10||length>(16u<<20)){put(frameHead,16);continue;}
        frameKept=length+16<=BACKLOG_BYTES-used&&(used<BACKLOG_BYTES/4||frameHead[9]==0);
        frameRest=length;
        if(frameKept)put(frameHead,16);else lost+=16;
    }
}
static int capture(int master){
    long long end=captureMs?now()+captureMs:-1, firstData=-1;
    int injecting=injectPath!=NULL;long long injectAt=-1;
    startedAt=now();
    /* The pages of the backlog are taken from the system only when they are used. */
    unsigned char buf[16384];
    ring=malloc(BACKLOG_BYTES);
    if(!ring){status("backlog_no_memory");return 2;}
    long long bytes=0, maxOutputWait=0, waitStarted=-1, thawAt=0;
    int told=0;
    unsigned outputStalls=0;
    const char *reason="timer";
    int error=0, rc=0, ending=0;
    for(;;){
        long long current=now();
        if(cancelled){reason="signal_stop";break;}
        if(!ending && end>=0 && current>=end)ending=1;
        if(ending && (!used || (waitStarted>=0 && current-waitStarted>=2000)))break;
        if(used && waitStarted>=0 && current-waitStarted>=OUTPUT_STALL_LIMIT_MS){reason="output_timeout";rc=4;break;}
        if(appPid>1 && used && waitStarted>=0 && current-waitStarted>=700 && current>=thawAt){
            int tell=!told&&current-waitStarted>=3000;
            if(tell)told=1;
            thaw(current-waitStarted,tell);thawAt=now()+500;
        }
        if(injecting && firstData>=0 && !ending){
            if(injectAt<0)injectAt=firstData+1500;
            if(current>=injectAt){injecting=injectNext(master);injectAt=now()+50;}
        }
        struct pollfd p[3]={
            {.fd=ending?-1:master,.events=POLLIN},
            {.fd=STDIN_FILENO,.events=POLLIN},
            {.fd=STDOUT_FILENO,.events=used?POLLOUT:0}
        };
        int res=poll(p,3,injecting&&firstData>=0?20:200);
        if(res<0){
            if(errno==EINTR)continue;
            reason="capture_poll_error";error=errno;rc=4;break;
        }
        if(p[1].revents){reason="app_stop";break;}
        if(p[2].revents&(POLLERR|POLLHUP|POLLNVAL)){
            reason="output_poll_closed";error=p[2].revents;rc=4;break;
        }
        if(used && (p[2].revents&POLLOUT)){
            size_t part=used<BACKLOG_BYTES-head?used:BACKLOG_BYTES-head;
            if(part>65536)part=65536;
            ssize_t sent=write(STDOUT_FILENO,ring+head,part);
            if(sent==0 || (sent<0 && errno!=EAGAIN && errno!=EINTR)){
                reason="output_write_error";error=sent<0?errno:0;rc=4;break;
            }
            if(sent>0){
                long long waited=now()-waitStarted;
                if(waited>maxOutputWait)maxOutputWait=waited;
                if(waited>=OUTPUT_STALL_LOG_MS)outputStalls++;
                head=(head+(size_t)sent)%BACKLOG_BYTES;used-=(size_t)sent;bytes+=sent;
                waitStarted=used?now():-1;
            }
        }
        if(ending)continue;
        if(p[0].revents&(POLLERR|POLLHUP|POLLNVAL)){
            reason="pty_poll_closed";error=p[0].revents;rc=4;ending=1;continue;
        }
        if(!(p[0].revents&POLLIN))continue;
        /* A full backlog is still read: the logger of the modem must not wait for the app. */
        ssize_t n=read(master,buf,sizeof(buf));
        if(n<0 && errno==EINTR)continue;
        if(n<=0){reason=n==0?"pty_eof":"pty_read_error";error=n<0?errno:0;rc=4;ending=1;continue;}
        if(firstData<0){firstData=now();fprintf(stderr,"first_data_ms=%lld\n",firstData-startedAt);fflush(stderr);}
        size_t before=used;
        store(buf,(size_t)n);
        if(!before&&used)waitStarted=now();
    }
    if(waitStarted>=0){
        long long waited=now()-waitStarted;
        if(waited>maxOutputWait)maxOutputWait=waited;
        if(waited>=OUTPUT_STALL_LOG_MS)outputStalls++;
    }
    fprintf(stderr,"capture_end=%s detail=%d capture_bytes=%lld output_stalls=%u max_output_wait_ms=%lld max_backlog=%zu lost_bytes=%lld app_thaws=%u\n",
        reason,error,bytes,outputStalls,maxOutputWait,maxUsed,lost,thaws);
    free(ring);
    return rc?rc:bytes?0:2;
}
/* Optional argv[4]: numbers of EM messages, comma separated (#MSG_EM_ID_MAPPING of the modem's layout). A child asks the
   modem for them the way the engineering menu does, AT+EINFO=<flag|8>,<number>,0 on the AT socket NSG uses too, and takes
   it back with ,1 when the pipe from the worker ends: at the normal end and also when the worker was killed. A number with a
   plus sign is a message the modem sends by itself: it is switched on and left so. */
#define EM_MAX 64
static int emType[EM_MAX],emOn[EM_MAX],emKeep[EM_MAX],emCount;static unsigned emLines[EM_MAX];
static char atLine[4096];static size_t atFill;
static void emParse(const char *s){
    while(*s&&emCount<EM_MAX){
        char *e;long v=strtol(s,&e,10);
        if(e==s||v<0||v>1029||(*e&&*e!=',')){emCount=0;return;}
        emKeep[emCount]=*s=='+';
        emType[emCount++]=(int)v;s=*e?e+1:e;
    }
}
/* Reads what came: 1 OK, -1 an error, 0 nothing final before the time is over; +EINFO goes to flag. */
static int atRead(int fd,int ms,int *flag,int quitFd){
    long long until=now()+ms;
    for(;;){
        long long left=until-now();if(left<=0)return 0;
        struct pollfd p[2]={{.fd=fd,.events=POLLIN},{.fd=quitFd,.events=POLLIN}};
        int r=poll(p,quitFd<0?1:2,(int)left);
        if(r<0&&errno!=EINTR)return -1;
        if(r<=0)continue;
        if(quitFd>=0&&p[1].revents)return 2;
        if(!p[0].revents)continue;
        char b[1024];ssize_t n=read(fd,b,sizeof(b));
        if(n<0&&(errno==EINTR||errno==EAGAIN))continue;
        if(n<=0)return -1;
        int final=0;
        for(ssize_t i=0;i<n;i++){
            if(b[i]!='\r'&&b[i]!='\n'){if(b[i]&&atFill<sizeof(atLine)-1)atLine[atFill++]=b[i];continue;}
            atLine[atFill]=0;atFill=0;
            if(!strcmp(atLine,"OK"))final=1;
            else if(strstr(atLine,"ERROR")==atLine||!strncmp(atLine,"+CME",4))final=-1;
            else if(!strncmp(atLine,"+EINFO:",7)&&flag)*flag=atoi(atLine+7);
            else if(!strncmp(atLine,"+ENWINFO:",9)){int t=atoi(atLine+9);for(int k=0;k<emCount;k++)if(emType[k]==t)emLines[k]++;}
        }
        if(final&&quitFd<0)return final;
    }
}
static int atSend(int fd,const char *command,int ms,int *flag){
    char b[64];int n=snprintf(b,sizeof(b),"%s\r",command);
    if(write(fd,b,(size_t)n)!=n)return -1;
    return atRead(fd,ms,flag,-1);
}
static int atOpen(void){
    int fd=socket(AF_UNIX,SOCK_STREAM|SOCK_CLOEXEC,0);if(fd<0)return -1;
    struct sockaddr_un a={.sun_family=AF_UNIX};strcpy(a.sun_path,ATCI);
    if(connect(fd,(struct sockaddr*)&a,sizeof(a))){close(fd);return -1;}
    return fd;
}
static void emList(char *out,size_t size,int wanted){
    size_t n=0;out[0]=0;
    for(int k=0;k<emCount&&n<size;k++)if(emOn[k]==wanted)n+=(size_t)snprintf(out+n,size-n,n?",%d":"%d",emType[k]);
}
static void emRequest(int quit){
    int started=0,flag=-1,fd=atOpen();
#ifndef HOST_TEST
    if(fd<0){
        char state[PROP_VALUE_MAX]={0};__system_property_get("init.svc." ATCI_SERVICE,state);
        if(strcmp(state,"running")){__system_property_set("ctl.start",ATCI_SERVICE);started=1;}
        for(int i=0;i<10&&fd<0;i++){usleep(200000);fd=atOpen();}
    }
#endif
    char command[64],on[340],off[340];
    if(fd<0)fprintf(stderr,"em_request_error=socket:%d\n",errno);
    else if(atSend(fd,"AT+EINFO?",2000,&flag)!=1||flag<0)fprintf(stderr,"em_request_error=no_answer\n");
    else{
        struct pollfd p={.fd=quit,.events=POLLIN};
        for(int k=0;k<emCount&&poll(&p,1,0)==0;k++){
            snprintf(command,sizeof(command),"AT+EINFO=%d,%d,0",flag|8,emType[k]);
            /* Without an answer it may still have been taken: it is given back too. */
            int r=atSend(fd,command,1000,NULL);emOn[k]=r==1?1:r==0?2:-1;
        }
        emList(on,sizeof(on),1);emList(off,sizeof(off),-1);
        fprintf(stderr,"em_request flag=%d on=%s refused=%s\n",flag,on,off);fflush(stderr);
        int came;while((came=atRead(fd,60000,NULL,quit))==0){}
        /* The socket may be lost earlier; the modem is told at the end of the capture all the same. */
        if(came<0){close(fd);while(poll(&p,1,-1)<0&&errno==EINTR){}fd=atOpen();}
        int back=0,all=0;long long until=now()+4000;
        atFill=0;
        for(int k=0;fd>=0&&k<emCount&&now()<until;k++)if(emOn[k]>0&&!emKeep[k]){
            all++;snprintf(command,sizeof(command),"AT+EINFO=%d,%d,1",flag|8,emType[k]);if(atSend(fd,command,500,NULL)==1)back++;
        }
        if(fd>=0&&!(flag&8)){snprintf(command,sizeof(command),"AT+EINFO=%d",flag);atSend(fd,command,500,NULL);}
        fprintf(stderr,"em_request_end back=%d/%d lines=",back,all);
        for(int k=0;k<emCount;k++)if(emLines[k])fprintf(stderr,"%d:%u,",emType[k],emLines[k]);
        fputc('\n',stderr);
    }
    if(fd>=0)close(fd);
#ifndef HOST_TEST
    if(started)__system_property_set("ctl.stop",ATCI_SERVICE);
#endif
    (void)started;fflush(stderr);
}
/* Which SIM the AT service speaks for: a slot from 0, unset for the first. */
#ifdef HOST_TEST
static void simGet(char *v){FILE *f=fopen("atci.sim","r");v[0]=0;if(f){if(!fgets(v,8,f))v[0]=0;fclose(f);}}
static void simSet(const char *v){FILE *f=fopen("atci.sim","w");if(f){fputs(v,f);fclose(f);}}
#else
#define ATCI_SIM "persist.vendor.service.atci.sim"
static void simGet(char *v){v[0]=0;__system_property_get(ATCI_SIM,v);}
static void simSet(const char *v){__system_property_set(ATCI_SIM,v);usleep(100000);}
#endif
/* One command and its answer to out, without the final line. 1 OK, 0 refused, -1 no answer in time or the socket is lost. */
static int atAsk(int fd,const char *command,int ms,char *out,size_t size){
    size_t n=strlen(command),fill=0,line=0;out[0]=0;
    char b[512];
    if(n+2>sizeof(b))return -1;
    snprintf(b,sizeof(b),"%s\r",command);
    if(write(fd,b,n+1)!=(ssize_t)n+1)return -1;
    long long until=now()+ms;
    for(;;){
        int left=(int)(until-now());struct pollfd p={.fd=fd,.events=POLLIN};
        if(left<=0)return -1;
        int ready=poll(&p,1,left);
        if(ready<0&&errno!=EINTR)return -1;
        if(ready<=0)continue;
        ssize_t got=read(fd,b,sizeof(b));
        if(got<0&&(errno==EINTR||errno==EAGAIN))continue;
        if(got<=0)return -1;
        for(ssize_t i=0;i<=got;i++){
            int end=i==got||b[i]=='\r'||b[i]=='\n'||!b[i];
            if(!end){if(fill+2<size)out[fill++]=b[i];continue;}
            out[fill]=0;
            const char *t=out+line;
            int ok=!strcmp(t,"OK"),bad=!strcmp(t,"ERROR")||(i<got&&(!strncmp(t,"+CME ERROR",10)||!strncmp(t,"+CMS ERROR",10)));
            if(ok){out[line]=0;return 1;}
            if(bad)return 0;
            if(i==got)break;
            if(!strncmp(t,"AT",2)||!*t)fill=line; /* the echo, an empty line */
            else{out[fill++]='\n';line=fill;}
        }
    }
}
/* "at <slot> <MCCMNC of the SIM> <command>…": the answers go to stdout. Nothing is sent if another SIM answers. */
static int atMode(int argc,char **argv){
    if(argc<5||strspn(argv[2],"01")!=1||argv[2][1]){puts("error=arguments");return 2;}
    char before[128];static char reply[65536]; /* the list of all commands is long */
    simGet(before);
    int turned=strcmp(before[0]?before:"0",argv[2])!=0,started=0,rc=0,fd;
    if(turned)simSet(argv[2]);
    fd=atOpen();
#ifndef HOST_TEST
    if(fd<0){
        char state[PROP_VALUE_MAX]={0};__system_property_get("init.svc." ATCI_SERVICE,state);
        if(strcmp(state,"running")){__system_property_set("ctl.start",ATCI_SERVICE);started=1;}
        for(int i=0;i<15&&fd<0;i++){usleep(200000);fd=atOpen();}
    }
#endif
    if(fd<0){printf("error=socket %d\n",errno);rc=3;}
    else{
        /* The answer is the number of the subscriber: compared here, never printed. */
        int r=atAsk(fd,"AT+CIMI",5000,reply,sizeof(reply));
        const char *imsi=reply+strcspn(reply,"0123456789");
        size_t n=strlen(argv[3]);
        if(r<0){puts("error=no_answer");rc=3;}
        else if(r==0||strlen(imsi)<10||n<5||strncmp(imsi,argv[3],n)){puts("error=other_sim");rc=4;}
        memset(reply,0,sizeof(reply));
        for(int i=4;i<argc&&!rc;i++){
            printf("> %s\n",argv[i]);
            r=atAsk(fd,argv[i],12000,reply,sizeof(reply));
            if(r>=0)printf("%s%s= %s\n",reply,r==0?"\n":"",r?"OK":"ERROR");
            else{puts("error=no_answer");rc=3;} /* a late answer would be taken for the next one */
        }
        close(fd);
    }
#ifndef HOST_TEST
    if(started)__system_property_set("ctl.stop",ATCI_SERVICE);
#endif
    (void)started;
    if(turned)simSet(before[0]?before:"0");
    fflush(stdout);return rc;
}
/* Pids of the running programs: match 1 — our capture helpers but this one, 0 — the logger. Sends sig; the count of them. */
static char ended[32]="emdlogger";
static int signalAll(int ours,int sig){
    DIR *d=opendir(PROC);struct dirent *e;int count=0;
    if(!d)return 0;
    while((e=readdir(d))){
        int pid=atoi(e->d_name);char path[64],text[512]={0};
        if(pid<=1||pid==getpid())continue;
        if(ours){
            snprintf(path,sizeof(path),PROC "/%d/exe",pid);
            if(readlink(path,text,sizeof(text)-1)<=0||!strstr(text,"/libmtkcapture.so"))continue;
            /* One that asks the AT service holds no port. */
            snprintf(path,sizeof(path),PROC "/%d/cmdline",pid);memset(text,0,sizeof(text));
            int fd=open(path,O_RDONLY|O_CLOEXEC);ssize_t n=fd<0?0:read(fd,text,sizeof(text)-1);if(fd>=0)close(fd);
            size_t first=strlen(text)+1;
            if(n>(ssize_t)first&&(!strcmp(text+first,"at")||!strcmp(text+first,"free")))continue;
        }else{
            snprintf(path,sizeof(path),PROC "/%d/comm",pid);
            FILE *f=fopen(path,"re");if(!f)continue;
            int is=fgets(text,sizeof(text),f)&&loggerName(text);fclose(f);
            if(!is)continue;
            text[strcspn(text,"\n")]=0;snprintf(ended,sizeof(ended),"%.31s",text);
        }
        count++;
        if(kill(pid,sig))fprintf(stderr,"free_signal_error=%d\n",errno);
    }
    closedir(d);return count;
}
/* The logger answers, is ready, and lets the port go. */
static int loggerReady(void){
    char reply[256]={0};struct stat node;int fd=connect_logger(0);
    if(fd<0){fprintf(stderr,"free_logger=no_socket errno=%d\n",errno);return 0;}
    int ok=request(fd,"getstatus",reply,sizeof(reply))==0&&(idle(reply)||!strcmp(reply,"getstatus,1"))&&stock_route_available(fd,&node);
    close(fd);return ok;
}
#ifdef HOST_TEST
#define END SIGUSR1 /* the test itself plays the logger */
#else
#define END SIGKILL
#endif
/* "free": takes the modem from whoever holds it. An older helper is asked to end, the logger to stop its output (the same
   command as at our own end), and a logger that does not let go is ended: init starts it anew. */
static int freeMode(int lock){
    force=1;
    if(flock(lock,LOCK_EX|LOCK_NB)){
        fprintf(stderr,"free_old_helpers=%d\n",signalAll(1,SIGTERM));
        int got=0;for(int i=0;i<80&&!got;i++){usleep(100000);got=flock(lock,LOCK_EX|LOCK_NB)==0;}
        if(!got){status("session_locked_or_unavailable");return 3;}
    }
    if(recover()){status("recovery_conflict");return 3;}
    char reply[256]={0};
    int fd=connect_logger(1);
    if(fd>=0){if(request(fd,"deep_pause",reply,sizeof(reply)))status("free_pause=no_answer");close(fd);}
    for(int i=0;i<3;i++){usleep(400000);if(loggerReady()){status("free=paused");return 0;}}
    fprintf(stderr,"free_logger_ended=%d\n",signalAll(0,END));
    for(int i=0;i<10;i++){
        sleep(1);
#ifndef HOST_TEST
        if(i==3&&!signalAll(0,0))__system_property_set("ctl.start",ended);
#endif
        if(loggerReady()){status("free=restarted");return 0;}
    }
    status("free=failed");return 4;
}
int main(int argc,char **argv){
    int at=argc>1&&!strcmp(argv[1],"at"),freeing=argc>1&&!strcmp(argv[1],"free");
    if(!at&&!freeing){
    if(argc>1){long v=strtol(argv[1],NULL,10);if(v==0||(v>=10&&v<=3600))captureMs=v*1000LL;}
    if(argc>2&&argv[2][0]=='/')injectPath=argv[2];
    if(argc>3)appPid=atoi(argv[3]);
    if(argc>4)emParse(argv[4]);
    force=argc>5&&!strcmp(argv[5],"force");
    }
    signal(SIGPIPE,SIG_IGN);signal(SIGTERM,cancel);signal(SIGINT,cancel);
#ifndef HOST_TEST
    char platform[PROP_VALUE_MAX]={0};__system_property_get("ro.board.platform",platform);
#endif
    if(!at&&anyModem()){status("bad_any_modem");return 2;}
#ifndef HOST_TEST
    /* The commands to the modem itself stay with the checked chip. */
    if(geteuid()!=0||(!any&&strcmp(platform,"mt6897"))){status("requires_root_mt6897");return 2;}
#endif
    if(any)fprintf(stderr,"any_modem=%s %s\n",NODE,SOCK);
    if(at)return atMode(argc,argv);
    if(mkdir(WORK,0700)&&errno!=EEXIST){perror("workdir");return 2;}
    int lock=open(WORK,O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);struct stat st;
    if(lock<0||fstat(lock,&st)||st.st_uid!=geteuid()||(st.st_mode&077)||(!freeing&&flock(lock,LOCK_EX|LOCK_NB))){status("session_locked_or_unavailable");return 2;}
    if(freeing)return freeMode(lock);
    if(recover()){status("recovery_conflict");return 3;}
    // The parent keeps the same flock across fork and repairs our journal if the worker dies.
    pid_t child=fork();
    if(child<0){perror("fork");return 2;}
    if(child>0){
#ifdef HOST_TEST
        fprintf(stderr,"worker=%d\n",(int)child);
#endif
        int ws;pid_t waited;
        do{waited=waitpid(child,&ws,0);if(waited<0&&errno==EINTR&&cancelled)kill(child,SIGTERM);}while(waited<0&&errno==EINTR);
        if(waited<0)return 3;
        if(!WIFEXITED(ws) && access(JOURNAL,F_OK)==0){
            int pause=connect_logger(1);char answer[256]={0};
            if(pause>=0){if(request(pause,"deep_pause",answer,sizeof(answer)))status("pause_unconfirmed");close(pause);}
            status("worker_interrupted");
        }
        if(recover()){status("recovery_conflict");return 3;}
        if(WIFSIGNALED(ws))fprintf(stderr,"worker_signal=%d\n",WTERMSIG(ws));
        else if(WIFEXITED(ws))fprintf(stderr,"worker_exit=%d\n",WEXITSTATUS(ws));
        return WIFEXITED(ws)?WEXITSTATUS(ws):3;
    }
    int sock=connect_logger(0);if(sock<0){perror("connect_logger");return 2;}
    char reply[256]={0};int master=-1,slave=-1,attempted=0,rc=2;char name[128];
    pid_t em=-1;int emPipe[2]={-1,-1};
    if(request(sock,"getstatus",reply,sizeof(reply))){status("status_unconfirmed");goto finish;}
    struct stat stock;
    const struct stat *expected=NULL;
#ifdef HOST_TEST
    if(!idle(reply)){status("idle_state_unconfirmed");goto finish;}
    (void)stock;
#else
    if(!idle(reply)&&strcmp(reply,"getstatus,1"))route_reason("unexpected_logger_status",0);
    if((!idle(reply)&&strcmp(reply,"getstatus,1"))||!stock_route_available(sock,&stock)){
        status("stock_route_unconfirmed");goto finish;
    }
    expected=&stock;
#endif
    if(openpty(&master,&slave,name,NULL,NULL)){perror("openpty");goto finish;}
    struct termios raw;if(tcgetattr(slave,&raw)){perror("tcgetattr");goto finish;}
    cfmakeraw(&raw);
    if(tcsetattr(slave,TCSANOW,&raw)||fchmod(slave,0660)){perror("pty_setup");goto finish;}
#ifndef HOST_TEST
    if(fchown(slave,2000,1007)){perror("pty_owner");goto finish;}
#endif
    struct pollfd app={.fd=STDIN_FILENO,.events=POLLIN};
    if(cancelled||poll(&app,1,0)!=0){status("cancelled");goto finish;}
#ifndef HOST_TEST
    struct stat checked;
    if(!stock_route_available(sock,&checked)||checked.st_ino!=stock.st_ino||checked.st_dev!=stock.st_dev){
        status("stock_route_changed");goto finish;
    }
#endif
    if(own_link(name,expected)){status("route_setup_failed");goto finish;}
    attempted=1;
    if(request(sock,"deep_start,1",reply,sizeof(reply))||strcmp(reply,"deep_start,1,1")){status("start_unconfirmed");goto finish;}
    if(fcntl(1,F_SETFL,fcntl(1,F_GETFL)|O_NONBLOCK)<0)goto finish;
    status("capture_started");
    if(emCount&&pipe2(emPipe,O_CLOEXEC)==0){
        em=fork();
        if(em==0){
            close(emPipe[1]);close(lock);close(sock);close(master);close(slave);
            int null=open("/dev/null",O_RDWR);if(null>=0){dup2(null,STDIN_FILENO);dup2(null,STDOUT_FILENO);}
            signal(SIGTERM,SIG_IGN);signal(SIGINT,SIG_IGN);
            emRequest(emPipe[0]);_exit(0);
        }
        close(emPipe[0]);
    }
    rc=capture(master);
finish:
    if(emPipe[1]>=0)close(emPipe[1]);
    close(sock);
    if(attempted){
        // Use a fresh connection: a delayed start acknowledgement must not be read as a pause response.
        int stop=connect_logger(1);
        if(stop<0||request(stop,"deep_pause",reply,sizeof(reply))||strcmp(reply,"deep_pause,1")){status("pause_unconfirmed");rc=3;}
        if(stop>=0)close(stop);
    }
    if(recover()){status("recovery_conflict");rc=3;}
    if(master>=0)close(master);
    if(slave>=0)close(slave);
    if(em>0)for(int i=0;i<50&&waitpid(em,NULL,WNOHANG)==0;i++)usleep(100000);
    close(lock);return rc;
}

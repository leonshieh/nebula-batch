
"""
生成作业关系调度的mock数据
- 生成4个工程内部作业关系调度文件，每个1000条数据（包含时间字段）
- 生成1个工程间作业关系调度文件，1000条数据
- 生成工程mock表（子系统名称就是工程名称）
- 生成文件节点和文件-作业关系边
- 使用标准csv库避免pandas性能问题

关键改进：
1. 链路结构完整：每个作业有1-3个上游依赖，形成多层级链路
2. 跨工程依赖引用真实存在的作业名称
3. 每个作业支持多个上游依赖（空格分隔）
"""

import os
import random
import csv
from datetime import datetime, timedelta

OUTPUT_DIR = 'data'
ENGINEERS = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
ENGINEER_JOBS_COUNT = 1000
CROSS_ENGINEER_JOBS_COUNT = 1000
FILES_PER_JOB = 2

JOB_TYPES = ['cd', 'exp', 'proc', 'load', 'transform']

BUSINESS_DOMAINS = [
    'IFM_AA', 'IFM_AE', 'IFM_P02', 'IFM_P03', 'IFM_P05',
    'PRF_ACCT', 'PRF_ACD', 'PRF_ALL', 'PRF_APPL', 'PRF_APPT',
    'PRF_BDHA', 'PRF_BDH', 'PRF_C1', 'PRF_CCBS', 'PRF_CMNTY',
    'PRF_CMPGN', 'PRF_CONF', 'PRF_COPR', 'PRF_CS', 'PRF_CUST',
    'PRF_CUS', 'PRF_DBOC', 'PRF_DCCS', 'PRF_DCCY', 'PRF_DESK'
]

SUFFIXES = ['CD', 'EXP', 'PROC', 'LOAD', 'TRANSFORM']

APPLICATION_SYSTEMS = ['应用系统A', '应用系统B', '应用系统C', '应用系统D']

FILE_CATEGORIES = ['配置文件', '数据文件', '日志文件', '参数文件', '映射文件', '临时文件', '校验文件', '报告文件']

FILE_DESCRIPTIONS = {
    'input': ['上游系统推送的源数据文件', '批量作业输入参数配置', '外部系统传输的业务数据', 'ETL抽取的原始数据', '接口接收的对账数据', '系统间交换的配置信息'],
    'output': ['批量作业处理结果输出', '加工后的业务数据文件', '作业执行日志输出', '对账结果文件', '数据质量校验报告', '汇总统计结果文件']
}

SCRIPT_TYPES = ['shell', 'python', 'perl', 'bat']


def generate_job_name(engineer, job_type, domain, index):
    eng_suffix = engineer.split('_')[-1]
    return f"job_{eng_suffix}_{job_type}_{domain}_{index}"


def generate_random_time(base_date, min_hours=0, max_hours=72):
    hours = random.randint(min_hours, max_hours)
    return (base_date + timedelta(hours=hours)).strftime('%Y-%m-%d %H:%M:%S')


def generate_internal_engineering_jobs(engineer, count):
    """生成工程内部作业关系，确保链路完整
    
    策略：
    1. 先生成基础作业（无依赖），约20%
    2. 后续作业从已有作业中选择1-3个作为上游
    3. 每个作业记录所有上游依赖（用逗号分隔）
    """
    jobs = []
    all_job_names = []
    base_date = datetime(2026, 4, 1, 0, 0, 0)
    
    base_jobs_count = max(50, count // 5)
    
    for i in range(1, base_jobs_count + 1):
        job_name = generate_job_name(engineer, 'exp', random.choice(BUSINESS_DOMAINS), i)
        all_job_names.append(job_name)
        
        script_name = f"{job_name}.{random.choice(SCRIPT_TYPES)}"
        
        auto_start_time = ''
        if random.random() < 0.05:
            auto_start_time = generate_random_time(base_date, 0, 24)
        
        latest_start_time = ''
        latest_end_time = ''
        if random.random() < 0.05:
            latest_start_time = generate_random_time(base_date, 24, 48)
            latest_end_time = generate_random_time(base_date, 48, 72)
        
        jobs.append([i, engineer, job_name, script_name, '', auto_start_time, latest_start_time, latest_end_time])
    
    for i in range(base_jobs_count + 1, count + 1):
        job_type = random.choice(JOB_TYPES)
        domain = random.choice(BUSINESS_DOMAINS)
        job_name = generate_job_name(engineer, job_type, domain, i)
        
        script_name = f"{job_name}.{random.choice(SCRIPT_TYPES)}"
        
        upstream_count = random.randint(1, min(3, len(all_job_names)))
        upstream_jobs = random.sample(all_job_names, upstream_count)
        upstream_job_str = ' '.join(upstream_jobs)
        
        auto_start_time = ''
        latest_start_time = ''
        latest_end_time = ''
        if random.random() < 0.05:
            latest_start_time = generate_random_time(base_date, 24, 48)
            latest_end_time = generate_random_time(base_date, 48, 72)
        
        jobs.append([i, engineer, job_name, script_name, upstream_job_str, auto_start_time, latest_start_time, latest_end_time])
        all_job_names.append(job_name)
    
    return jobs, all_job_names


def generate_cross_engineering_jobs(engineers, all_jobs_by_engineer, count):
    """生成工程间作业关系，确保引用真实存在的作业
    
    关键：从各工程实际存在的作业中选择，避免断链
    """
    jobs = []
    step_index = 1
    
    for i in range(count):
        upstream_engineer = random.choice(engineers)
        downstream_engineer = random.choice([e for e in engineers if e != upstream_engineer])
        
        upstream_job = random.choice(all_jobs_by_engineer[upstream_engineer])
        downstream_job = random.choice(all_jobs_by_engineer[downstream_engineer])
        
        dependency_type = 'EXTERNAL'
        
        upstream_file = ''
        received_file = ''
        if random.random() < 0.7:
            upstream_file = f"f_{upstream_job.split('_')[-2]}_{random.randint(1000, 9999)}.csv"
            received_file = f"f_{downstream_job.split('_')[-2]}_d_{random.randint(1000, 9999)}.csv"
        
        jobs.append([step_index, upstream_engineer, downstream_engineer, upstream_job, downstream_job, dependency_type, upstream_file, received_file])
        step_index += 1
    
    return jobs


def generate_projects(engineers):
    projects = []
    for i, engineer in enumerate(engineers):
        project_name = engineer
        application_system = APPLICATION_SYSTEMS[i]
        projects.append([project_name, application_system])
    return projects


def generate_file_name_for_job(job_name, project_name, file_index):
    job_suffix = job_name.split('_')[-1] if '_' in job_name else '1'
    file_types = ['csv', 'txt', 'dat', 'xml']
    file_type = random.choice(file_types)
    return f"data_{job_suffix}_{file_index}.{file_type}"


def generate_files_and_edges(engineers, all_jobs_by_engineer):
    """生成文件节点和文件-作业关系边，使用真实作业名称"""
    files = []
    file_index = 1
    
    for engineer in engineers:
        for job_name in all_jobs_by_engineer[engineer]:
            num_files = random.randint(1, 3)
            for f_idx in range(num_files):
                file_name = generate_file_name_for_job(job_name, engineer, file_index)
                direction = 'input' if random.random() < 0.5 else 'output'
                file_category = random.choice(FILE_CATEGORIES)
                description = random.choice(FILE_DESCRIPTIONS[direction])
                files.append([file_name, engineer, direction, job_name, file_category, description])
                file_index += 1
    
    return files


def write_csv_file(file_path, headers, data):
    os.makedirs(os.path.dirname(file_path), exist_ok=True)
    with open(file_path, 'w', newline='', encoding='utf-8') as f:
        writer = csv.writer(f)
        writer.writerow(headers)
        writer.writerows(data)
    print(f"生成文件: {file_path}, 数据量: {len(data)}")


def main():
    all_jobs_by_engineer = {}
    
    for engineer in ENGINEERS:
        data, job_names = generate_internal_engineering_jobs(engineer, ENGINEER_JOBS_COUNT)
        all_jobs_by_engineer[engineer] = job_names
        headers = ['操作步骤序号', '子系统名称', '作业名称', '脚本名称', '依赖作业', 'auto_start_time', 'latest_start_time', 'latest_end_time']
        file_path = os.path.join(OUTPUT_DIR, 'internal_jobs', f'{engineer}_internal_jobs.csv')
        write_csv_file(file_path, headers, data)
    
    data = generate_cross_engineering_jobs(ENGINEERS, all_jobs_by_engineer, CROSS_ENGINEER_JOBS_COUNT)
    headers = ['操作步骤序号', '上游工程', '下游工程', '上游作业名称', '本作业名称', '依赖类型', '上游发送的文件名称', '本系统接收的文件名称']
    file_path = os.path.join(OUTPUT_DIR, 'cross_jobs', 'cross_engineer_jobs.csv')
    write_csv_file(file_path, headers, data)
    
    data = generate_projects(ENGINEERS)
    headers = ['project_name', 'application_system']
    file_path = os.path.join(OUTPUT_DIR, 'projects', 'projects.csv')
    write_csv_file(file_path, headers, data)
    
    files = generate_files_and_edges(ENGINEERS, all_jobs_by_engineer)
    write_csv_file(os.path.join(OUTPUT_DIR, 'files', 'files.csv'), ['file_name', 'project_name', 'direction', 'job_name', 'file_category', 'description'], files)
    
    print("\n所有文件生成完成！")
    for eng, names in all_jobs_by_engineer.items():
        print(f"  {eng}: {len(names)} 个作业")


if __name__ == '__main__':
    main()
